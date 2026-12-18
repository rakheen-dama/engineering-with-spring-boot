package com.engineeringwithspringboot.showcase.digitalwallet.funding.cashouts;

import static com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Stub.answerLost;
import static com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Stub.refusal;
import static com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Stub.unreached;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Contract;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.FakeWallet.Place;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.FundingTest;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Ids;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Person;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Money out: held first, paid out once, and given back only on a clear no. */
class CashOutTest extends FundingTest {

    private String started(Person person, long amount, String status) {
        var reply = api.cashOut(person, Ids.next("k"), amount);
        assertThat(reply.status()).as("%s", reply.body()).isEqualTo(202);
        assertThat(reply.text("status")).isEqualTo(status);
        return reply.text("id");
    }

    private String paid(Person person, long amount) {
        var id = started(person, amount, "sent");
        NETWORK.settle(id, "paid");
        api.event("payout.paid", id);
        awaitStatus(id, "paid");
        return id;
    }

    @Test
    void isHeldThenPaidOnce() {
        var ben = person(3_000);
        var reply = api.cashOut(ben, "k", 2_000);
        assertThat(reply.status()).isEqualTo(202);
        Contract.fits("CashOut", reply.body());
        assertThat(reply.text("status")).isEqualTo("sent");
        assertThat(reply.steps()).containsExactly("requested", "on_hold", "sent");
        var id = reply.text("id");
        assertThat(WALLET.place(ben.accountId())).isEqualTo(new Place(1_000, 2_000, 0));

        NETWORK.settle(id, "paid");
        api.event("payout.paid", id);
        awaitStatus(id, "paid");
        assertThat(WALLET.place(ben.accountId())).isEqualTo(new Place(1_000, 0, 2_000));
        assertThat(NETWORK.count(id)).isOne();
        assertThat(WALLET.movements).filteredOn(m -> m.reference().equals(id))
                .extracting("key").containsExactly("cash-out-hold:" + id, "cash-out-paid:" + id);
        var steps = api.get(ben.userId(), "/api/cash-outs/" + id).body().required("steps");
        assertThat(steps.valueStream().map(step -> step.required("movementId").isNull() ? null
                : step.required("movementId").asString()).toList())
                .as("which of the ledger's movements each step made")
                .containsExactly(null, "mv_cash-out-hold:" + id, null, "mv_cash-out-paid:" + id);
    }

    @Test
    void nothingIsHeldWhenThereIsNotEnough_andTheKeyKeepsSayingSo() {
        var dan = person(7_000);
        var first = api.cashOut(dan, "k", 7_001);
        assertThat(first.status()).isEqualTo(422);
        assertThat(first.text("code")).isEqualTo("insufficient-funds");
        assertThat(first.text("detail")).isEqualTo("You have 70.00");
        assertThat(first.body().required("balance").asLong()).isEqualTo(7_000);
        assertThat(NETWORK.calls("payout", dan.bankAtNetwork())).isZero();

        WALLET.receive(dan.accountId(), 5_000);
        var again = api.cashOut(dan, "k", 7_001);
        assertThat(again.status()).isEqualTo(422);
        assertThat(again.body()).isEqualTo(first.body());
        var id = recorded(dan, "cash_outs");
        assertThat(api.get(dan.userId(), "/api/cash-outs/" + id).steps()).containsExactly("requested", "refused");
        assertThat(column(id, "next_check_at")).isNull();
        assertThat(WALLET.place(dan.accountId())).isEqualTo(new Place(12_000, 0, 0));
    }

    @Test
    void noAnswerKeepsTheMoneyOnHold() {
        var ada = person(5_000);
        NETWORK.on("payout", ada.bankAtNetwork(), answerLost());
        var reply = api.cashOut(ada, "k", 2_000);
        assertThat(reply.status()).isEqualTo(202);
        assertThat(reply.text("status")).isEqualTo("unconfirmed");
        assertThat(reply.facts()).containsExactly("no-answer", "asking");
        var id = reply.text("id");
        assertThat(NETWORK.calls("payout", ada.bankAtNetwork())).as("one try").isOne();
        assertThat(count("SELECT count(*) FROM cash_outs WHERE id = ? AND next_check_at <= now() + interval '5 seconds'", id))
                .as("asked in 5 s, not 30").isOne();
        assertThat(WALLET.place(ada.accountId())).isEqualTo(new Place(3_000, 2_000, 0));

        NETWORK.on("find", id, refusal(504, "network-quiet"));
        due(id);
        awaitQuestions(id, 1);
        await().untilAsserted(() -> assertThat(NETWORK.calls("find", id)).isOne());
        assertThat(status(id)).isEqualTo("unconfirmed");

        NETWORK.reset();
        NETWORK.settle(id, "paid");
        due(id);
        awaitStatus(id, "paid");
        var after = api.get(ada.userId(), "/api/cash-outs/" + id);
        assertThat(after.text("learnedBy")).isEqualTo("lookup");
        assertThat(after.steps()).containsExactly("requested", "on_hold", "unconfirmed", "paid");
        assertThat(NETWORK.count(id)).isOne();
        assertThat(WALLET.place(ada.accountId())).isEqualTo(new Place(3_000, 0, 2_000));
    }

    @Test
    void aPayoutThatNeverArrivedIsSentAgainUnderItsKey() {
        var ada = person(5_000);
        NETWORK.on("payout", ada.bankAtNetwork(), unreached());
        var id = started(ada, 2_000, "unconfirmed");
        NETWORK.reset();
        due(id);
        awaitStatus(id, "sent");
        assertThat(NETWORK.count(id)).isOne();
    }

    /** Gap 5, a payout. */
    @Test
    void aClearRefusalGivesTheMoneyBackAtOnce() {
        var ada = person(5_000);
        NETWORK.on("payout", ada.bankAtNetwork(), refusal(422, "payout-refused"));
        var reply = api.cashOut(ada, "k", 2_000);
        assertThat(reply.status()).isEqualTo(202);
        assertThat(reply.text("status")).isEqualTo("given_back");
        assertThat(reply.text("learnedBy")).isEqualTo("answer");
        assertThat(reply.text("nextCheckAt")).isNull();
        assertThat(WALLET.kinds(reply.text("id"))).containsExactly("cash_out_hold", "cash_out_given_back");
        assertThat(WALLET.place(ada.accountId())).isEqualTo(new Place(5_000, 0, 0));
    }

    @Test
    void aRefusalWhoseMoneyCouldNotGoBackYetGoesBackLater() {
        var ada = person(5_000);
        NETWORK.on("payout", ada.bankAtNetwork(), refusal(422, "payout-refused"));
        WALLET.on("cash_out_given_back", ada.accountId(), unreached());
        var id = started(ada, 2_000, "on_hold");
        assertThat(WALLET.place(ada.accountId())).isEqualTo(new Place(3_000, 2_000, 0));
        WALLET.reset();
        due(id);
        awaitStatus(id, "given_back");
        assertThat(WALLET.place(ada.accountId())).isEqualTo(new Place(5_000, 0, 0));
        assertThat(NETWORK.count(id)).isZero();
    }

    @Test
    void anyOther4xxKeepsTheMoneyOnHold() {
        var ada = person(5_000);
        NETWORK.on("payout", ada.bankAtNetwork(), refusal(400, "invalid-request"));
        var id = started(ada, 2_000, "unconfirmed");
        assertThat(WALLET.kinds(id)).containsExactly("cash_out_hold");
    }

    /** Gap 4: the lesson answered 503, and paid out twice when the user tried again. */
    @Test
    void aWalletThatDoesNotAnswerTheHold_itFinishesByItself() {
        var ada = person(5_000);
        WALLET.on("cash_out_hold", ada.accountId(), unreached());
        var reply = api.cashOut(ada, "k", 2_000);
        assertThat(reply.status()).isEqualTo(202);
        assertThat(reply.text("status")).isEqualTo("requested");
        assertThat(WALLET.calls("cash_out_hold", ada.accountId())).as("two tries").isEqualTo(2);
        assertThat(NETWORK.calls("payout", ada.bankAtNetwork())).as("nothing is paid that isn't held").isZero();
        var id = reply.text("id");

        WALLET.reset();
        due(id);
        awaitStatus(id, "sent");
        assertThat(WALLET.place(ada.accountId())).isEqualTo(new Place(3_000, 2_000, 0));
        assertThat(NETWORK.count(id)).isOne();
    }

    @Test
    void aHoldWhoseAnswerWasLostIsFoundUnderItsKey() {
        var ada = person(5_000);
        WALLET.on("cash_out_hold", ada.accountId(), answerLost());
        var id = started(ada, 2_000, "requested");
        WALLET.reset();
        due(id);
        awaitStatus(id, "sent");
        assertThat(WALLET.place(ada.accountId())).isEqualTo(new Place(3_000, 2_000, 0));
    }

    @Test
    void aHoldThatIsRefusedLaterEndsIt() {
        var ada = person(5_000);
        WALLET.on("cash_out_hold", ada.accountId(), unreached());
        var id = started(ada, 2_000, "requested");
        WALLET.receive(ada.accountId(), -4_000);
        WALLET.reset();
        due(id);
        awaitStatus(id, "refused");
        assertThat(NETWORK.count(id)).isZero();
        assertThat(column(id, "next_check_at")).isNull();
    }

    /** A no that isn't about the balance is nobody's answer to a customer, and won't change by asking again. */
    @Test
    void aHoldTheWalletWillNotMakeIsForAPerson() {
        var ada = person(5_000);
        WALLET.on("cash_out_hold", ada.accountId(), refusal(409, "movement-recorded"));
        var id = started(ada, 2_000, "needs_person");
        assertThat(column(id, "next_check_at")).isNull();
        assertThat(NETWORK.calls("payout", ada.bankAtNetwork())).isZero();
    }

    @Test
    void aFailedPayoutGoesBack() {
        var ada = person(5_000);
        var id = started(ada, 1_000, "sent");
        NETWORK.settle(id, "failed");
        api.event("payout.failed", id);
        awaitStatus(id, "given_back");
        assertThat(api.get(ada.userId(), "/api/cash-outs/" + id).text("failureCode")).isEqualTo("account_closed");
        assertThat(WALLET.place(ada.accountId())).isEqualTo(new Place(5_000, 0, 0));
    }

    /** Gap 6. */
    @Test
    void aPayoutTheBankSendsBackAfterItWasPaidIsReturnedByItself() {
        var ada = person(5_000);
        var id = paid(ada, 1_000);
        NETWORK.settle(id, "returned");
        api.event("payout.returned", id);
        awaitStatus(id, "returned");
        assertThat(WALLET.kinds(id)).containsExactly("cash_out_hold", "cash_out_paid", "cash_out_returned");
        assertThat(WALLET.place(ada.accountId())).isEqualTo(new Place(5_000, 0, 0));
        assertThat(api.get(ada.userId(), "/api/cash-outs/" + id).text("learnedBy")).isEqualTo("event");
    }

    @Test
    void aReturnWeHearOfBeforeThePaymentIsBookedAsBoth() {
        var ada = person(5_000);
        var id = started(ada, 1_000, "sent");
        NETWORK.settle(id, "returned");
        api.event("payout.returned", id);
        awaitStatus(id, "returned");
        assertThat(api.get(ada.userId(), "/api/cash-outs/" + id).steps())
                .containsExactly("requested", "on_hold", "sent", "paid", "returned");
        assertThat(WALLET.place(ada.accountId())).isEqualTo(new Place(5_000, 0, 0));
    }

    /** Between the two bookings the wallet goes away. */
    @Test
    void aReturnIsBookedWhenTheWalletIsBack() {
        var ada = person(5_000);
        var id = started(ada, 1_000, "sent");
        WALLET.on("cash_out_returned", ada.accountId(), unreached());
        NETWORK.settle(id, "returned");
        api.event("payout.returned", id);
        awaitStatus(id, "paid");
        await().untilAsserted(() -> assertThat(WALLET.calls("cash_out_returned", ada.accountId())).isEqualTo(2));
        assertThat(column(id, "next_check_at")).isNotNull();
        WALLET.reset();
        due(id);
        awaitStatus(id, "returned");
        assertThat(WALLET.place(ada.accountId())).isEqualTo(new Place(5_000, 0, 0));
    }

    /** "Look now" isn't done with until somebody has looked. */
    @Test
    void aReturnIsAskedAboutUntilTheNetworkAnswers() {
        var ada = person(5_000);
        var id = paid(ada, 1_000);
        NETWORK.settle(id, "returned");
        NETWORK.on("find", id, unreached());
        int before = questions(id);
        api.event("payout.returned", id);
        awaitQuestions(id, before + 1);
        await().untilAsserted(() -> assertThat(NETWORK.calls("find", id)).isEqualTo(before + 1));
        assertThat(column(id, "next_check_at")).isNotNull();
        NETWORK.reset();
        due(id);
        awaitStatus(id, "returned");
    }

    @Test
    void anotherAmountIsBookedByNobody() {
        var ada = person(5_000);
        var id = started(ada, 1_000, "sent");
        NETWORK.of(id).amount = 1_100;
        NETWORK.settle(id, "paid");
        api.event("payout.paid", id);
        awaitStatus(id, "needs_person");
        assertThat(WALLET.place(ada.accountId())).as("on hold until a person looks").isEqualTo(new Place(4_000, 1_000, 0));
    }

    /** J4.1: silence, not an error. The request gives up after 5 s. */
    @Test
    void aBankThatSaysNothingAtAll() {
        var ada = person(5_000);
        try (var silence = NETWORK.stopAfter("payout", ada.bankAtNetwork())) {
            long start = System.nanoTime();
            var reply = api.cashOut(ada, "k", 2_000);
            assertThat((System.nanoTime() - start) / 1e9).isBetween(4.5, 8.0);
            silence.awaitArrival();
            assertThat(reply.text("status")).isEqualTo("unconfirmed");
            assertThat(reply.body().at("/facts/0/text").asString())
                    .matches("no answer after 5 s: 20\\.00 stays on hold, asking again at \\d\\d:\\d\\d:\\d\\d UTC");
            assertThat(WALLET.place(ada.accountId())).isEqualTo(new Place(3_000, 2_000, 0));
            assertThat(NETWORK.count(reply.text("id"))).isOne();
        }
    }

    /** A person is told, the lookups go on, and an outcome that comes after all still settles it. */
    @Test
    void afterTwelveHoursOfSilenceAPersonLooksAndWeKeepAsking() {
        for (var outcome : List.of("paid", "failed")) {
            var ada = person(5_000);
            var id = started(ada, 1_000, "sent");
            NETWORK.on("find", id, unreached());
            age(id, "13 hours");
            due(id);
            awaitStatus(id, "needs_person");
            assertThat(WALLET.place(ada.accountId())).isEqualTo(new Place(4_000, 1_000, 0));
            assertThat(column(id, "next_check_at")).as("asked again").isNotNull();
            assertThat(api.get(ada.userId(), "/api/cash-outs/" + id).text("nextCheckAt")).isNotNull();

            NETWORK.reset();
            NETWORK.settle(id, outcome);
            due(id);
            awaitStatus(id, outcome.equals("paid") ? "paid" : "given_back");
            awaitRest(id, 2);
            assertThat(api.get(ada.userId(), "/api/cash-outs/" + id).text("learnedBy")).isEqualTo("lookup");
            assertThat(WALLET.place(ada.accountId())).isEqualTo(outcome.equals("paid")
                    ? new Place(4_000, 0, 1_000) : new Place(5_000, 0, 0));
        }
    }

    /** The network may have dropped our key by then: sent again, it could pay twice. */
    @Test
    void afterTwelveHoursAPayoutTheNetworkHasNeverHeardOfIsNotSentAgain() {
        var ada = person(5_000);
        NETWORK.on("payout", ada.bankAtNetwork(), unreached());
        var id = started(ada, 1_000, "unconfirmed");
        NETWORK.reset();
        age(id, "13 hours");
        due(id);
        awaitStatus(id, "needs_person");
        int before = questions(id);
        due(id);
        awaitQuestions(id, before + 1);
        await().untilAsserted(() -> assertThat(NETWORK.calls("find", id)).isEqualTo(before + 1));
        assertThat(column(id, "next_check_at")).isNotNull();
        assertThat(NETWORK.count(id)).isZero();

        NETWORK.add(id, 1_000, "paid");                 // it had it all the time
        due(id);
        awaitStatus(id, "paid");
        assertThat(NETWORK.count(id)).isOne();
    }

    /** Real payouts take days: "processing" is an answer, and one lost answer after it isn't silence. */
    @Test
    void aPayoutTheNetworkCallsProcessingNeverNeedsAPersonByAgeAlone() {
        var ada = person(5_000);
        var id = started(ada, 1_000, "sent");
        age(id, "3 days");
        askedAgain(id);
        assertThat(status(id)).isEqualTo("sent");
        NETWORK.on("find", id, unreached());
        askedAgain(id);
        assertThat(status(id)).isEqualTo("sent");
        assertThat(column(id, "next_check_at")).isNotNull();
        NETWORK.reset();
        NETWORK.settle(id, "paid");
        due(id);
        awaitStatus(id, "paid");
    }

    private void askedAgain(String id) {
        long before = NETWORK.calls("find", id);
        due(id);
        await().untilAsserted(() -> assertThat(NETWORK.calls("find", id)).isEqualTo(before + 1));
        await().during(java.time.Duration.ofMillis(300)).until(() -> true);   // the round writes down what it heard
    }

    /** Nothing that the network says later changes it: two amounts are for a person to explain. */
    @Test
    void anotherAmountStaysWithAPerson() {
        var ada = person(5_000);
        var id = started(ada, 1_000, "sent");
        NETWORK.of(id).amount = 1_100;
        NETWORK.settle(id, "paid");
        api.event("payout.paid", id);
        awaitStatus(id, "needs_person");
        awaitRest(id, 1);
        int before = questions(id);
        NETWORK.of(id).amount = 1_000;
        api.event("payout.paid", id);
        awaitRest(id, before + 1);
        assertThat(status(id)).isEqualTo("needs_person");
        assertThat(WALLET.kinds(id)).containsExactly("cash_out_hold");
    }

    /** The twelve hours are the network's. */
    @Test
    void aWalletThatWasAwayForADayDoesNotCostThePayout() {
        var ada = person(5_000);
        WALLET.on("cash_out_hold", ada.accountId(), unreached());
        var id = started(ada, 1_000, "requested");
        age(id, "1 day");
        WALLET.reset();
        due(id);
        awaitStatus(id, "sent");
        int before = questions(id);
        due(id);
        awaitQuestions(id, before + 1);
        await().untilAsserted(() -> assertThat(NETWORK.calls("find", id)).isPositive());
        NETWORK.settle(id, "paid");
        due(id);
        awaitStatus(id, "paid");
    }
}
