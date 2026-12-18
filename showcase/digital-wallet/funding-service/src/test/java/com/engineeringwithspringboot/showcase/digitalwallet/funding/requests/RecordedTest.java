package com.engineeringwithspringboot.showcase.digitalwallet.funding.requests;

import static com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Stub.unreached;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.FakeWallet.Place;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.FundingTest;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Person;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Stub.Answer;
import org.junit.jupiter.api.Test;

/** The wallet says that a step has been recorded already. Which one was it? That decides, not the refusal. */
class RecordedTest extends FundingTest {

    /** The step is made, and whoever asked hears of it only as a refusal. */
    private void twinWasFirst(String step, Person person) {
        WALLET.on(step, person.accountId(), effect -> {
            effect.get();
            return Answer.problem(409, "movement-recorded");
        });
    }

    private String movementOf(Person person, String id, String step) {
        var path = (id.startsWith("tu_") ? "/api/top-ups/" : "/api/cash-outs/") + id;
        return api.get(person.userId(), path).body().required("steps").valueStream()
                .filter(s -> s.required("step").asString().equals(step)).findFirst().orElseThrow()
                .required("movementId").asString();
    }

    @Test
    void aHoldThatItsTwinMadeIsAHold() {
        var ada = person(5_000);
        twinWasFirst("cash_out_hold", ada);
        var reply = api.cashOut(ada, "k", 2_000);
        assertThat(reply.text("status")).as("%s", reply.body()).isEqualTo("sent");
        assertThat(movementOf(ada, reply.text("id"), "on_hold")).isEqualTo("mv_cash-out-hold:" + reply.text("id"));
        assertThat(WALLET.place(ada.accountId())).isEqualTo(new Place(3_000, 2_000, 0));
    }

    @Test
    void aPaymentAReturnAndWhatWasGivenBackToo() {
        var ada = person(5_000);
        for (var step : new String[] {"cash_out_paid", "cash_out_given_back", "cash_out_returned"}) {
            twinWasFirst(step, ada);
        }
        var paid = api.cashOut(ada, "paid", 100).text("id");
        NETWORK.settle(paid, "paid");
        api.event("payout.paid", paid);
        awaitStatus(paid, "paid");
        assertThat(movementOf(ada, paid, "paid")).isEqualTo("mv_cash-out-paid:" + paid);
        NETWORK.settle(paid, "returned");
        api.event("payout.returned", paid);
        awaitStatus(paid, "returned");

        var failed = api.cashOut(ada, "failed", 200).text("id");
        NETWORK.settle(failed, "failed");
        api.event("payout.failed", failed);
        awaitStatus(failed, "given_back");
        assertThat(WALLET.place(ada.accountId())).isEqualTo(new Place(5_000, 0, 0));
    }

    @Test
    void aTopUpThatItsTwinCreditedIsCredited() {
        var ada = person(0);
        twinWasFirst("top_up", ada);
        var id = api.topUp(ada, "k", 1_000).text("id");
        NETWORK.settle(id, "succeeded");
        api.event("charge.succeeded", id);
        awaitStatus(id, "credited");
        assertThat(WALLET.place(ada.accountId()).balance()).isEqualTo(1_000);
    }

    @Test
    void theOtherOutcomeStillNeedsAPerson() {
        var ada = person(5_000);
        var id = api.cashOut(ada, "k", 2_000).text("id");
        WALLET.book("cash_out_given_back", ada.accountId(), 2_000, id);
        NETWORK.settle(id, "paid");
        api.event("payout.paid", id);
        awaitStatus(id, "needs_person");
        assertThat(WALLET.kinds(id)).containsExactly("cash_out_hold", "cash_out_given_back");
    }

    @Test
    void nobodyDecidesUntilTheWalletSaysWhichItWas() {
        var ada = person(5_000);
        var id = api.cashOut(ada, "k", 2_000).text("id");
        twinWasFirst("cash_out_paid", ada);
        WALLET.on("recorded", id, unreached());
        NETWORK.settle(id, "paid");
        api.event("payout.paid", id);
        await().untilAsserted(() -> assertThat(WALLET.calls("recorded", id)).isPositive());
        assertThat(status(id)).isEqualTo("sent");
        WALLET.reset();
        due(id);
        awaitStatus(id, "paid");
        assertThat(WALLET.place(ada.accountId())).isEqualTo(new Place(3_000, 0, 2_000));
    }
}
