package com.engineeringwithspringboot.showcase.paymentsystem.payments.charges;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.Api.Reply;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.PaymentsTest;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.RowLock;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.VaultStub.Answer;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.VaultStub.Held;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** An attempt still at the network, while the sweeper or a settlement looks at it. The first verdict stands. */
class LateOutcomeTest extends PaymentsTest {

    private static final String NOT_SETTLED = "{\"status\":\"failed\",\"resolvedBy\":\"settlement\",\"declineCode\":\"not_settled\"}";

    @Autowired
    private AbandonedCharges abandoned;

    private String payment;
    private String attempt;
    private Held atTheNetwork;
    private Future<Reply> charge;

    @BeforeEach
    void chargeThatWaitsForTheNetwork() throws Exception {
        payment = api.newPayment(merchant);
        var token = vault.approved();
        atTheNetwork = vault.hold(token, 1);
        charge = threads.submit(() -> api.charge(merchant, payment, token, null));
        atTheNetwork.awaitArrival();
        attempt = onlyAttempt(payment);
    }

    @Test
    void theSweeperLeavesALiveChargeAlone() throws Exception {
        madeSecondsAgo(55);
        int before = changes(payment).size();

        abandoned.sweep();

        assertThat(column("transactions", attempt, "status")).isEqualTo("pending");
        assertThat(changes(payment)).hasSize(before);
        atTheNetwork.answer(Answer.APPROVED);
        assertThat(charge.get().get("/status")).isEqualTo("succeeded");
    }

    @Test
    void anAbandonedChargeIsUnknownAndItsLateApprovalStillCounts() throws Exception {
        madeSecondsAgo(61);
        int before = changes(payment).size();

        abandoned.sweep();
        abandoned.sweep();

        assertThat(changes(payment).subList(before, changes(payment).size())).containsExactly("attempt unknown");
        assertThat(column("transactions", attempt, "unknown_reason")).isEqualTo("abandoned");
        assertThat(paymentStatus(payment)).isEqualTo("processing");
        assertThat(api.payment(merchant, payment).text())
                .contains("found abandoned after 60 s: the process that started this charge stopped");

        atTheNetwork.answer(Answer.APPROVED);

        assertThat(charge.get().get("/status")).isEqualTo("succeeded");
        assertThat(paymentStatus(payment)).isEqualTo("succeeded");
        assertThat(changes(payment)).endsWith("attempt unknown", "attempt succeeded", "payment succeeded");
    }

    @Test
    void noAnswerAfterTheSweeperChangesNothing() throws Exception {
        madeSecondsAgo(61);
        abandoned.sweep();
        int before = changes(payment).size();

        atTheNetwork.answer(Answer.NO_ANSWER);

        assertThat(charge.get().get("/status")).isEqualTo("unknown");
        assertThat(changes(payment)).hasSize(before);
        assertThat(column("transactions", attempt, "unknown_reason")).isEqualTo("abandoned");
    }

    /** The sweep's snapshot says pending, but somebody is recording the answer at that very moment. */
    @Test
    void theSweeperSkipsARowSomebodyIsRecordingOn() throws Exception {
        madeSecondsAgo(61);
        int before = changes(payment).size();
        try (var _ = RowLock.on("transactions", attempt)) {
            abandoned.sweep();
        }
        assertThat(changes(payment)).hasSize(before);
        atTheNetwork.answer(Answer.APPROVED);
        charge.get();
    }

    @Test
    void anApprovalAfterASettlementChangesNothing() throws Exception {
        assertThat(api.resolve(attempt, NOT_SETTLED).status()).isEqualTo(200);
        int before = changes(payment).size();

        atTheNetwork.answer(Answer.APPROVED);

        assertThat(charge.get().get("/status")).as("what it is now, not what came late").isEqualTo("failed");
        assertThat(column("transactions", attempt, "resolved_by")).isEqualTo("settlement");
        assertThat(paymentStatus(payment)).isEqualTo("requires_payment_method");
        assertThat(changes(payment)).hasSize(before);
    }

    @Test
    void noAnswerAfterASettlementChangesNothing() throws Exception {
        api.resolve(attempt, "{\"status\":\"succeeded\",\"resolvedBy\":\"settlement\",\"authCode\":\"1\",\"last4\":\"4242\"}");
        int before = changes(payment).size();

        atTheNetwork.answer(Answer.NO_ANSWER);

        assertThat(charge.get().get("/status")).isEqualTo("succeeded");
        assertThat(charge.get().get("/card/last4")).isEqualTo("4242");
        assertThat(changes(payment)).hasSize(before).endsWith("attempt succeeded", "payment succeeded");
    }

    private void madeSecondsAgo(int seconds) {
        jdbc.sql("UPDATE transactions SET created_at = now() - make_interval(secs => :age) WHERE id = :id")
                .param("age", seconds).param("id", attempt).update();
    }
}
