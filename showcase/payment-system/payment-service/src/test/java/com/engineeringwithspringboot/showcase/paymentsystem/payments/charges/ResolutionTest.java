package com.engineeringwithspringboot.showcase.paymentsystem.payments.charges;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.Api;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.Ids;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.PaymentsTest;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.VaultStub.Answer;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** reconciliation-service settles what we couldn't find out ourselves. */
class ResolutionTest extends PaymentsTest {

    private static final String SUCCEEDED = "{\"status\":\"succeeded\",\"resolvedBy\":\"inquiry\",\"authCode\":\"014467\",\"last4\":\"9999\"}";
    private static final String FAILED = "{\"status\":\"failed\",\"resolvedBy\":\"inquiry\",\"declineCode\":\"not_received\"}";

    private String payment;
    private String attempt;

    @BeforeEach
    void unknownCharge() {
        payment = api.newPayment(merchant);
        attempt = api.charge(merchant, payment, vault.token(Answer.NO_ANSWER), null).get("/id");
    }

    @Test
    void theVerdictMovesThePaymentOnceHoweverOftenItComes() {
        for (int i = 0; i < 3; i++) {
            var state = api.resolve(attempt, SUCCEEDED);
            assertThat(state.status()).isEqualTo(200);
            assertThat(state.get("/status")).isEqualTo("succeeded");
            assertThat(state.get("/resolvedBy")).isEqualTo("inquiry");
            assertThat(state.get("/paymentIntent")).isEqualTo(payment);
            assertThat(state.get("/merchantId")).isEqualTo(merchant);
        }

        assertThat(changes(payment)).containsExactly("payment requires_payment_method", "payment processing",
                "attempt pending", "attempt unknown", "attempt succeeded", "payment succeeded");
        assertThat(column("transactions", attempt, "card_last4")).as("ours is kept").isEqualTo("4242");
        assertThat(api.payment(merchant, payment).text()).contains("no answer came in time");
    }

    @Test
    void theOppositeVerdictIsRefused() {
        api.resolve(attempt, SUCCEEDED);

        var opposite = api.resolve(attempt, FAILED);

        assertThat(opposite.status()).isEqualTo(409);
        assertThat(opposite.get("/code")).isEqualTo("transaction-settled-differently");
        assertThat(opposite.get("/transactionStatus")).isEqualTo("succeeded");
        assertThat(paymentStatus(payment)).isEqualTo("succeeded");
        assertThat(changes(payment)).hasSize(6);
    }

    @Test
    void aFailedVerdictLetsTheCustomerPayAgain() {
        api.resolve(attempt, FAILED);

        var read = api.payment(merchant, payment);
        assertThat(read.get("/status")).isEqualTo("requires_payment_method");
        assertThat(read.get("/lastError")).isEqualTo("not_received");
        assertThat(api.charge(merchant, payment, vault.approved(), null).get("/status")).isEqualTo("succeeded");
    }

    @Test
    void theChargesOwnTraceIsKeptAndThePaymentFollowsTheCallers() {
        var charged = column("transactions", attempt, "traceparent");
        var trace = "4bf92f3577b34da6a3ce929d0e0e4736";

        api.send("POST", "/internal/transactions/" + attempt + "/resolution", Api.RECONCILIATION, null, SUCCEEDED,
                Map.of("traceparent", "00-" + trace + "-00f067aa0ba902b7-00"));

        assertThat(column("transactions", attempt, "traceparent")).isEqualTo(charged);
        assertThat(column("payment_intents", payment, "traceparent")).startsWith("00-" + trace);
    }

    @Test
    void whatIsMissingOrUnknownIsRefused() {
        assertThat(api.resolve(attempt, "{\"status\":\"failed\",\"resolvedBy\":\"inquiry\"}").get("/errors/0/field"))
                .as("the merchant is told why").isEqualTo("declineCode");
        assertThat(api.resolve(attempt, "{\"status\":\"unknown\",\"resolvedBy\":\"inquiry\"}").status()).isEqualTo(400);
        assertThat(api.resolve(attempt, "{\"status\":\"succeeded\",\"resolvedBy\":\"me\"}").status()).isEqualTo(400);
        assertThat(api.resolve(Ids.next("tx_"), SUCCEEDED).status()).isEqualTo(404);
        assertThat(api.transaction("tx_1").status()).isEqualTo(404);
        assertThat(api.transaction(attempt).get("/status")).isEqualTo("unknown");
        assertThat(api.send("GET", "/internal/transactions/" + attempt, Api.GATEWAY, null, null, Map.of()).get("/code"))
                .isEqualTo("caller-not-allowed");
    }
}
