package com.engineeringwithspringboot.showcase.paymentsystem.payments.charges;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.Api.Reply;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.PaymentsTest;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.RowLock;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.VaultStub.Answer;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Future;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Never charged twice, never called failed without knowing, and no database connection held for a slow network. */
class ChargesTest extends PaymentsTest {

    @Test
    void anApprovedChargeIsFiveChangesInOrder() {
        var payment = api.newPayment(merchant);

        var attempt = api.charge(merchant, payment, vault.approved(), null);

        assertThat(attempt.status()).isEqualTo(201);
        assertThat(attempt.get("/status")).isEqualTo("succeeded");
        assertThat(attempt.get("/object")).isEqualTo("transaction");
        assertThat(attempt.get("/paymentIntent")).isEqualTo(payment);
        assertThat(attempt.get("/card/last4")).isEqualTo("4242");
        assertThat(attempt.get("/resolvedBy")).isEqualTo("network");
        assertThat(attempt.text()).contains("attempt recorded before the network was asked; no database connection held for",
                "card number erased from the vault 3 ms after the answer").doesNotContain("tok_");
        assertThat(changes(payment)).containsExactly("payment requires_payment_method", "payment processing",
                "attempt pending", "attempt succeeded", "payment succeeded");
        assertThat(vault.requests(payment).getFirst().path("reference").asString()).isEqualTo(attempt.get("/id"));
        assertThat(column("transactions", attempt.get("/id"), "traceparent")).startsWith("00-");

        var read = api.payment(merchant, payment);
        assertThat(read.get("/status")).isEqualTo("succeeded");
        assertThat(read.json().at("/transactions/0")).as("the same facts each time").isEqualTo(attempt.json());
    }

    @Test
    void aDeclinedChargeAwaitsAnotherCard() {
        var payment = api.newPayment(merchant);

        var declined = api.charge(merchant, payment, vault.token(Answer.DECLINED), null);

        assertThat(declined.status()).isEqualTo(201);
        assertThat(declined.get("/status")).isEqualTo("failed");
        assertThat(declined.get("/declineCode")).isEqualTo("card_declined");
        assertThat(api.payment(merchant, payment).get("/status")).isEqualTo("requires_payment_method");
        assertThat(api.payment(merchant, payment).get("/lastError")).isEqualTo("card_declined");
        assertThat(changes(payment)).endsWith("attempt failed", "payment requires_payment_method");

        assertThat(api.charge(merchant, payment, vault.approved(), null).get("/status")).isEqualTo("succeeded");
        assertThat(api.payment(merchant, payment).get("/lastError")).isNull();
        assertThat(attempts(payment)).isEqualTo(2);
    }

    @Test
    void twoChargesForOnePaymentAtOnceAskTheNetworkOnce() throws Exception {
        var payment = api.newPayment(merchant);
        var replies = new ArrayList<Future<Reply>>();
        try (var row = RowLock.on("payment_intents", payment)) {
            for (int i = 0; i < 2; i++) {
                replies.add(threads.submit(() -> api.charge(merchant, payment, vault.approved(), null)));
            }
            row.awaitWaiting(2);
        }

        assertThat(statuses(replies)).containsExactlyInAnyOrder(201, 409);
        assertThat(vault.asked(payment)).isEqualTo(1);
        assertThat(attempts(payment)).isEqualTo(1);
        assertThat(changes(payment)).hasSize(5).endsWith("payment succeeded");
    }

    @Test
    void oneKeyUsedTwiceAtOnceIsOneAttempt() throws Exception {
        var payment = api.newPayment(merchant);
        var token = vault.approved();
        var held = vault.hold(token, 1);
        var replies = new ArrayList<Future<Reply>>();
        try (var row = RowLock.on("payment_intents", payment)) {
            for (int i = 0; i < 2; i++) {
                replies.add(threads.submit(() -> api.charge(merchant, payment, token, "order-1")));
            }
            row.awaitWaiting(2);
        }
        held.awaitArrival();
        var duringTheFirst = api.charge(merchant, payment, token, "order-1");
        assertThat(duringTheFirst.status()).isEqualTo(409);
        assertThat(duringTheFirst.get("/code")).isEqualTo("idempotency-key-in-use");
        held.answer(Answer.APPROVED);
        assertThat(statuses(replies)).containsExactlyInAnyOrder(201, 409);

        var retry = api.charge(merchant, payment, token, "order-1");

        assertThat(retry.status()).isEqualTo(201);
        assertThat(retry.get("/id")).isEqualTo(onlyAttempt(payment));
        assertThat(retry.get("/status")).isEqualTo("succeeded");
        assertThat(retry.text()).contains("answered from idempotency key: first used 0 s ago");
        assertThat(api.payment(merchant, payment).json().at("/transactions/0")).isEqualTo(retry.json());
        assertThat(vault.asked(payment)).isEqualTo(1);
        assertThat(changes(payment)).as("a replay writes nothing to the payment").hasSize(5);
    }

    @Test
    void aKeyWithAnotherRequestIsRefused() {
        var payment = api.newPayment(merchant);
        var other = api.newPayment(merchant);
        var token = vault.approved();
        api.charge(merchant, payment, token, "order-2");

        for (var reused : List.of(api.charge(merchant, payment, vault.approved(), "order-2"),
                api.charge(merchant, other, token, "order-2"),
                api.post("/v1/payment-intents", merchant, "{\"amount\":1,\"currency\":\"usd\"}", "order-2"))) {
            assertThat(reused.status()).isEqualTo(422);
            assertThat(reused.get("/code")).isEqualTo("idempotency-key-reused");
        }
        assertThat(attempts(payment)).isEqualTo(1);
        assertThat(attempts(other)).isZero();
        assertThat(paymentStatus(other)).isEqualTo("requires_payment_method");
    }

    @Test
    void anotherMerchantsKeyIsNotOurs() {
        var neighbour = merchants.onboard("Neighbour").id();
        var mine = api.newPayment(merchant);
        var theirs = api.newPayment(neighbour);

        assertThat(api.charge(merchant, mine, vault.approved(), "same-key").status()).isEqualTo(201);
        assertThat(api.charge(neighbour, theirs, vault.approved(), "same-key").status()).isEqualTo(201);
    }

    /** A refusal rolls the claim back: the key still stands for the request the merchant has yet to make. */
    @Test
    void aRefusedRequestDoesNotUseUpItsKey() {
        var payment = api.newPayment(merchant);
        var token = vault.token(Answer.NO_ANSWER);
        api.charge(merchant, payment, token, null);
        var next = vault.approved();
        assertThat(api.charge(merchant, payment, next, "order-3").get("/code")).isEqualTo("payment-not-awaiting-card");

        api.resolve(onlyAttempt(payment), "{\"status\":\"failed\",\"resolvedBy\":\"inquiry\",\"declineCode\":\"not_received\"}");

        assertThat(api.charge(merchant, payment, next, "order-3").get("/status")).isEqualTo("succeeded");
    }

    @Test
    void aSlowVaultHoldsNoDatabaseConnection() throws Exception {
        int charges = POOL * 4;
        var token = vault.approved();
        var held = vault.hold(token, charges);
        var replies = new ArrayList<Future<Reply>>();
        var payments = Stream.generate(() -> api.newPayment(merchant)).limit(charges).toList();
        try {
            for (var payment : payments) {
                replies.add(threads.submit(() -> api.charge(merchant, payment, token, null)));
            }
            held.awaitArrival();

            var pool = dataSource.getHikariPoolMXBean();
            assertThat(pool.getActiveConnections()).as("connections in use while %d charges wait", charges).isZero();
            assertThat(payments).allSatisfy(payment -> assertThat(changes(payment)).as("recorded before the network was asked")
                    .containsExactly("payment requires_payment_method", "payment processing", "attempt pending"));
        } finally {
            held.answer(Answer.APPROVED);
        }
        assertThat(statuses(replies)).containsOnly(201);
    }

    static Stream<Arguments> noAnswers() {
        return Stream.of(
                Arguments.of("the network didn't answer the vault", Answer.NO_ANSWER),
                Arguments.of("the vault failed", Answer.problem(500, "unexpected")),
                Arguments.of("the vault's database is away", Answer.problem(503, "database-unavailable")),
                Arguments.of("the vault doesn't know us", Answer.problem(401, "caller-unknown")),
                Arguments.of("a proxy's 422", new Answer(422, "text/plain", "Unprocessable", 0)),
                Arguments.of("a proxy's 502", new Answer(502, "text/plain", "Bad Gateway", 0)),
                Arguments.of("a 200 that isn't an answer", new Answer(200, "text/html", "<html></html>", 0)),
                Arguments.of("a 200 without a status", Answer.json(200, "{}")),
                Arguments.of("a body that trickles in past the deadline", Answer.APPROVED.dribbled(100)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("noAnswers")
    void noAnswerLeavesTheOutcomeUnknown(String why, Answer answer) {
        var payment = api.newPayment(merchant);
        var asked = Instant.now();

        var attempt = api.charge(merchant, payment, vault.token(answer), "key-" + payment);

        assertThat(Duration.between(asked, Instant.now())).as("the deadline is 3 s").isLessThan(Duration.ofSeconds(6));
        assertThat(attempt.status()).isEqualTo(201);
        assertThat(attempt.get("/status")).isEqualTo("unknown");
        assertThat(attempt.get("/resolvedBy")).isNull();
        assertThat(attempt.text()).contains("\"no-answer\"", "the network may or may not have charged");
        assertThat(paymentStatus(payment)).isEqualTo("processing");
        assertThat(column("transactions", attempt.get("/id"), "unknown_reason")).isEqualTo("no_answer");
        assertThat(changes(payment)).containsExactly("payment requires_payment_method", "payment processing",
                "attempt pending", "attempt unknown");

        var again = api.charge(merchant, payment, vault.approved(), null);
        assertThat(again.status()).isEqualTo(409);
        assertThat(again.get("/code")).isEqualTo("payment-not-awaiting-card");
        assertThat(again.get("/paymentStatus")).isEqualTo("processing");
        assertThat(vault.asked(payment)).as("asked once, never retried").isEqualTo(1);
    }

    @Test
    void aTokenTheVaultRefusesFailsTheAttempt() {
        var payment = api.newPayment(merchant);

        var attempt = api.charge(merchant, payment, vault.token(Answer.TOKEN_USED), null);

        assertThat(attempt.get("/status")).isEqualTo("failed");
        assertThat(attempt.get("/declineCode")).isEqualTo("invalid_payment_method");
        assertThat(attempt.get("/resolvedBy")).isEqualTo("vault");
        assertThat(paymentStatus(payment)).isEqualTo("requires_payment_method");
    }

    @Test
    void cancelAndChargeAtOnceLeaveOneWinner() throws Exception {
        var payment = api.newPayment(merchant);
        Future<Reply> charge;
        Future<Reply> cancel;
        try (var row = RowLock.on("payment_intents", payment)) {
            charge = threads.submit(() -> api.charge(merchant, payment, vault.approved(), null));
            cancel = threads.submit(() -> api.cancel(merchant, payment));
            row.awaitWaiting(2);
        }

        if (charge.get().status() == 201) {
            assertThat(cancel.get().get("/code")).isEqualTo("payment-not-cancelable");
            assertThat(paymentStatus(payment)).isEqualTo("succeeded");
        } else {
            assertThat(cancel.get().status()).isEqualTo(200);
            assertThat(charge.get().get("/paymentStatus")).isEqualTo("canceled");
            assertThat(changes(payment)).containsExactly("payment requires_payment_method", "payment canceled");
            assertThat(vault.asked(payment)).isZero();
        }
    }

    private static List<Integer> statuses(List<Future<Reply>> replies) throws Exception {
        var statuses = new ArrayList<Integer>();
        for (var reply : replies) {
            statuses.add(reply.get().status());
        }
        return statuses;
    }
}
