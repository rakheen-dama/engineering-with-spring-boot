package com.engineeringwithspringboot.showcase.digitalwallet.funding.topups;

import static com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Stub.answerLost;
import static com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Stub.once;
import static com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Stub.refusal;
import static com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Stub.unreached;
import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Contract;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.FakeWallet.Place;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.FundingTest;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Ids;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Person;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Money in: charged once, credited once, and only when the network says the charge went through for this amount. */
class TopUpTest extends FundingTest {

    private String started(Person person, long amount) {
        var reply = api.topUp(person, Ids.next("k"), amount);
        assertThat(reply.status()).as("%s", reply.body()).isEqualTo(202);
        return reply.text("id");
    }

    @Test
    void isPendingUntilTheNetworkSaysItWentThrough() {
        var ada = person(0);
        var reply = api.topUp(ada, "k", 10_000);

        assertThat(reply.status()).isEqualTo(202);
        Contract.fits("TopUp", reply.body());
        assertThat(reply.text("status")).isEqualTo("pending");
        assertThat(reply.steps()).containsExactly("requested");
        assertThat(reply.facts()).containsExactly("asking");
        var id = reply.text("id");
        assertThat(WALLET.kinds(id)).isEmpty();

        NETWORK.settle(id, "succeeded");
        assertThat(api.event("charge.succeeded", id).status()).isEqualTo(204);
        awaitStatus(id, "credited");

        var after = api.get(ada.userId(), "/api/top-ups/" + id);
        assertThat(after.steps()).containsExactly("requested", "charged", "credited");
        assertThat(after.text("learnedBy")).isEqualTo("event");
        assertThat(after.text("nextCheckAt")).isNull();
        assertThat(after.facts()).containsExactly("learned");
        assertThat(WALLET.place(ada.accountId())).isEqualTo(new Place(10_000, 0, 0));
        assertThat(WALLET.movements).filteredOn(m -> m.reference().equals(id))
                .singleElement().satisfies(m -> assertThat(m.key()).isEqualTo("top-up:" + id));
    }

    @Test
    void anEventThatNeverComesIsNotNeeded() {
        var ada = person(0);
        var id = started(ada, 2_500);
        NETWORK.settle(id, "succeeded");
        due(id);
        awaitStatus(id, "credited");
        assertThat(api.get(ada.userId(), "/api/top-ups/" + id).text("learnedBy")).isEqualTo("lookup");
    }

    @Test
    void aDeclinedCardCreditsNothing() {
        var ada = person(0);
        var id = started(ada, 5_000);
        NETWORK.settle(id, "failed");
        api.event("charge.failed", id);
        awaitStatus(id, "declined");
        assertThat(api.get(ada.userId(), "/api/top-ups/" + id).text("declineCode")).isEqualTo("card_declined");
        assertThat(WALLET.kinds(id)).isEmpty();
    }

    /** Gap 3: the lesson charged the card of whoever it was told. */
    @Test
    void aPersonNobodyKnowsIsNeverCharged() {
        var stranger = person(0);                       // with a linked card
        WALLET.forget(stranger.userId());
        var reply = api.topUp(stranger, "k", 5_000);
        assertThat(reply.status()).isEqualTo(401);
        assertThat(reply.text("code")).isEqualTo("person-unknown");
        assertThat(NETWORK.calls("charge", stranger.cardAtNetwork())).isZero();
        assertThat(count("SELECT count(*) FROM top_ups WHERE user_id = ?", stranger.userId())).isZero();
    }

    @Test
    void aWalletThatDoesNotAnswerMeansNothingIsRecordedOrCharged() {
        var ada = person(0);
        WALLET.on("account", ada.userId(), unreached());
        var reply = api.topUp(ada, "k", 5_000);
        assertThat(reply.status()).isEqualTo(503);
        assertThat(reply.text("code")).isEqualTo("wallet-unavailable");
        assertThat(NETWORK.calls("charge", ada.cardAtNetwork())).isZero();
        assertThat(count("SELECT count(*) FROM top_ups WHERE user_id = ?", ada.userId())).isZero();
    }

    /** Gap 5, a charge. */
    @Test
    void aClearRefusalDeclinesItAtOnce() {
        var ada = person(0);
        NETWORK.on("charge", ada.cardAtNetwork(), refusal(422, "charge-refused"));
        var reply = api.topUp(ada, "k", 5_000);
        assertThat(reply.status()).isEqualTo(202);
        assertThat(reply.text("status")).isEqualTo("declined");
        assertThat(reply.text("learnedBy")).isEqualTo("answer");
        assertThat(reply.text("nextCheckAt")).isNull();
        assertThat(NETWORK.calls("charge", ada.cardAtNetwork())).as("a clear no isn't tried again").isOne();
    }

    /** Only the one code is a no: any other error leaves it open. */
    @Test
    void anyOther4xxSaysNothing() {
        var ada = person(0);
        NETWORK.on("charge", ada.cardAtNetwork(), refusal(400, "invalid-request"));
        var reply = api.topUp(ada, "k", 5_000);
        assertThat(reply.text("status")).isEqualTo("pending");
        assertThat(reply.facts()).contains("no-answer");
    }

    @Test
    void aLostAnswerIsAskedForAgainUnderTheSameKey() {
        var ada = person(0);
        NETWORK.on("charge", ada.cardAtNetwork(), once(answerLost()));
        var id = started(ada, 5_000);
        assertThat(NETWORK.calls("charge", ada.cardAtNetwork())).isEqualTo(2);
        assertThat(NETWORK.count(id)).as("charged once").isOne();
    }

    @Test
    void aChargeThatNeverArrivedIsSentAgainUnderItsKey() {
        var ada = person(0);
        NETWORK.on("charge", ada.cardAtNetwork(), unreached());
        var id = started(ada, 5_000);
        assertThat(NETWORK.count(id)).isZero();
        NETWORK.reset();
        due(id);
        awaitQuestions(id, 1);
        org.awaitility.Awaitility.await().untilAsserted(() -> assertThat(NETWORK.count(id)).isOne());
        NETWORK.settle(id, "succeeded");
        due(id);
        awaitStatus(id, "credited");
        assertThat(NETWORK.count(id)).isOne();
        assertThat(WALLET.place(ada.accountId())).isEqualTo(new Place(5_000, 0, 0));
    }

    /** J8.3, gap 7. */
    @Test
    void anotherAmountIsCreditedByNobody() {
        var ada = person(0);
        var id = started(ada, 1_000);
        NETWORK.of(id).amount = 1_100;
        NETWORK.settle(id, "succeeded");
        api.event("charge.succeeded", id);
        awaitStatus(id, "needs_person");
        var after = api.get(ada.userId(), "/api/top-ups/" + id);
        assertThat(after.steps()).containsExactly("requested", "charged", "needs_person");
        assertThat(after.text("nextCheckAt")).isNull();
        assertThat(WALLET.kinds(id)).isEmpty();
        assertThat(WALLET.place(ada.accountId()).balance()).isZero();
    }

    @Test
    void theMoneyComesWhenTheWalletIsBack() {
        var ada = person(0);
        var id = started(ada, 1_000);
        NETWORK.settle(id, "succeeded");
        WALLET.on("top_up", ada.accountId(), unreached());
        api.event("charge.succeeded", id);
        org.awaitility.Awaitility.await().untilAsserted(() ->
                assertThat(WALLET.calls("top_up", ada.accountId())).as("two tries").isEqualTo(2));
        var waiting = api.get(ada.userId(), "/api/top-ups/" + id);
        assertThat(waiting.text("status")).isEqualTo("pending");
        assertThat(waiting.steps()).contains("charged").doesNotContain("credited");
        assertThat(waiting.text("nextCheckAt")).isNotNull();

        WALLET.reset();
        due(id);
        awaitStatus(id, "credited");
        assertThat(WALLET.place(ada.accountId())).isEqualTo(new Place(1_000, 0, 0));
    }

    /** A person is told, the lookups go on, and an outcome that comes after all still settles it. */
    @Test
    void afterTwelveHoursOfSilenceAPersonLooksAndWeKeepAsking() {
        for (var outcome : List.of("succeeded", "failed")) {
            var ada = person(0);
            var id = started(ada, 1_000);
            NETWORK.on("find", id, unreached());
            age(id, "13 hours");
            due(id);
            awaitStatus(id, "needs_person");
            assertThat(api.get(ada.userId(), "/api/top-ups/" + id).text("nextCheckAt")).isNotNull();

            NETWORK.reset();
            NETWORK.settle(id, outcome);
            due(id);
            awaitStatus(id, outcome.equals("succeeded") ? "credited" : "declined");
            awaitRest(id, 2);
            assertThat(WALLET.place(ada.accountId()).balance()).isEqualTo(outcome.equals("succeeded") ? 1_000 : 0);
        }
    }

    @Test
    void afterTwelveHoursAChargeTheNetworkHasNeverHeardOfIsNotSentAgain() {
        var ada = person(0);
        NETWORK.on("charge", ada.cardAtNetwork(), unreached());
        var lost = started(ada, 1_000);
        NETWORK.reset();
        age(lost, "13 hours");
        due(lost);
        awaitStatus(lost, "needs_person");
        assertThat(column(lost, "next_check_at")).as("asked again").isNotNull();
        assertThat(NETWORK.count(lost)).as("the network may have forgotten its key by now: not sent again").isZero();
    }

    /** "Processing" is an answer, however old the charge is. */
    @Test
    void aChargeTheNetworkCallsProcessingNeverNeedsAPersonByAgeAlone() {
        var ada = person(0);
        var id = started(ada, 1_000);
        age(id, "3 days");
        due(id);
        org.awaitility.Awaitility.await().untilAsserted(() -> assertThat(NETWORK.calls("find", id)).isOne());
        NETWORK.settle(id, "succeeded");                // had it ended, a person would have to look
        var steps = api.get(ada.userId(), "/api/top-ups/" + id).steps();
        due(id);
        awaitStatus(id, "credited");
        assertThat(steps).doesNotContain("needs_person");
        assertThat(api.get(ada.userId(), "/api/top-ups/" + id).steps()).containsExactly("requested", "charged", "credited");
    }

    @Test
    void anOutcomeIsBookedHoweverLateItIs() {
        var ada = person(0);
        var id = started(ada, 1_000);
        NETWORK.settle(id, "succeeded");
        WALLET.on("top_up", ada.accountId(), unreached());
        age(id, "13 hours");
        due(id);
        org.awaitility.Awaitility.await().untilAsserted(() ->
                assertThat(WALLET.calls("top_up", ada.accountId())).isEqualTo(2));
        NETWORK.on("find", id, unreached());
        due(id);
        awaitQuestions(id, 2);
        org.awaitility.Awaitility.await().untilAsserted(() -> assertThat(NETWORK.calls("find", id)).isEqualTo(2));
        assertThat(status(id)).as("we know it was charged").isEqualTo("pending");
        NETWORK.reset();
        WALLET.reset();
        due(id);
        awaitStatus(id, "credited");
    }
}
