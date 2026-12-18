package com.engineeringwithspringboot.showcase.paymentsystem.shop;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.paymentsystem.shop.support.StubCopperbell;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

/** Orders and their charges: one attempt per idempotency key, and no verdict the shop doesn't have. */
class CheckoutTest extends ShopTest {

    @Test
    void anOrderIsCreatedWithItsPaymentAndThePagesCardFields() {
        var answer = http().send(HttpMethod.POST, "/orders", null);

        assertThat(answer.status()).isEqualTo(201);
        assertThat(answer.body().propertyNames()).containsExactlyInAnyOrder("id", "paymentIntent", "amount", "currency",
                "status", "declineCode", "cardFieldsUrl");
        assertThat(answer.text("id")).matches("ord_[0-9A-Za-z]{24}");
        assertThat(answer.text("status")).isEqualTo("awaiting_card");
        assertThat(answer.text("cardFieldsUrl")).isEqualTo("http://localhost:31100/v1/elements/card.html"
                + "?pk=pk_test_demo00000000000000000000&parent=http%3A%2F%2F127.0.0.1%3A" + port);
        assertThat(COPPERBELL.seen).filteredOn(s -> s.path().equals("/v1/payment-intents")).last().satisfies(sent -> {
            assertThat(sent.body()).isEqualTo("{\"amount\":2499,\"currency\":\"usd\",\"description\":\"One mug\"}");
            assertThat(sent.idempotencyKey()).isNotBlank();
        });
    }

    @Test
    void aPaidOrderIsPaid() {
        var order = order();
        var key = key();
        COPPERBELL.charges.add(StubCopperbell.attempt("succeeded", null));

        assertThat(pay(order, "tok_1", key).text("status")).isEqualTo("paid");

        assertThat(charges(order)).singleElement().satisfies(sent -> {
            assertThat(sent.body()).isEqualTo("{\"paymentMethod\":\"tok_1\"}");
            assertThat(sent.idempotencyKey()).isEqualTo(key);
        });
        var listed = demo("/charges?paymentIntent=" + order.paymentIntent()).body().get("items");
        assertThat(listed).singleElement().satisfies(charge -> {
            assertThat(charge.propertyNames()).containsExactlyInAnyOrder("at", "method", "path", "idempotencyKey", "body",
                    "answer");
            assertThat(charge.get("path").asString()).isEqualTo("/v1/payment-intents/" + order.paymentIntent() + "/transactions");
            assertThat(charge.get("body").asString()).isEqualTo("{\"paymentMethod\":\"tok_1\"}");
            assertThat(charge.get("answer").asInt()).isEqualTo(201);
        });
        assertThat(pay(order, "tok_2", key()).text("code")).isEqualTo("order-not-payable");
    }

    @Test
    void aDeclinedOrderCanBePaidWithAnotherCard() {
        var order = order();
        COPPERBELL.charges.add(StubCopperbell.attempt("failed", "card_declined"));
        COPPERBELL.charges.add(StubCopperbell.attempt("succeeded", null));

        var declined = pay(order, "tok_1", key());
        assertThat(declined.text("status")).isEqualTo("declined");
        assertThat(declined.text("declineCode")).isEqualTo("card_declined");
        var paid = pay(order, "tok_2", key());
        assertThat(paid.text("status")).isEqualTo("paid");
        assertThat(paid.text("declineCode")).isNull();
    }

    /** The shop answered Pay, the browser never got it, and the customer presses Pay again. */
    @Test
    void theSameKeyIsSentAgainEvenWhenTheOrderIsPaid() {
        var order = order();
        var key = key();
        COPPERBELL.charges.add(StubCopperbell.attempt("succeeded", null));
        COPPERBELL.charges.add(StubCopperbell.attempt("succeeded", null));
        pay(order, "tok_1", key);

        var again = pay(order, "tok_1", key);

        assertThat(again.status()).isEqualTo(200);
        assertThat(again.text("status")).isEqualTo("paid");
        assertThat(charges(order)).hasSize(2).allSatisfy(sent -> {
            assertThat(sent.idempotencyKey()).isEqualTo(key);
            assertThat(sent.body()).isEqualTo("{\"paymentMethod\":\"tok_1\"}");
        });
    }

    @Test
    void aFirstAttemptSentAgainDoesntUndoThePaymentAfterIt() {
        var order = order();
        var first = key();
        COPPERBELL.charges.add(StubCopperbell.attempt("failed", "card_declined"));
        COPPERBELL.charges.add(StubCopperbell.attempt("succeeded", null));
        COPPERBELL.charges.add(StubCopperbell.attempt("failed", "card_declined"));
        pay(order, "tok_1", first);
        pay(order, "tok_2", key());

        assertThat(pay(order, "tok_1", first).text("status")).isEqualTo("paid");
    }

    /** No answer, an answer of 5xx, or "unknown": the shop doesn't know either, and nobody may pay again. */
    @Test
    void withoutAVerdictTheOrderIsProcessing() {
        for (var reply : new StubCopperbell.Reply[] {StubCopperbell.NO_ANSWER, StubCopperbell.problem(504, "upstream-timeout"),
                StubCopperbell.attempt("unknown", null), StubCopperbell.problem(409, "idempotency-key-in-use"),
                StubCopperbell.problem(409, "payment-not-awaiting-card", "paymentStatus", "processing")}) {
            var order = order();
            COPPERBELL.intents.get(order.paymentIntent()).status = "processing";
            COPPERBELL.charges.add(reply);

            assertThat(pay(order, "tok_1", key()).text("status")).isEqualTo("processing");
            assertThat(pay(order, "tok_2", key()).status()).as("another attempt").isEqualTo(409);
            assertThat(status(order)).isEqualTo("processing");
            assertThat(charges(order)).hasSize(1);
        }
    }

    @Test
    void whileProcessingCopperbellIsAsked() {
        var paid = processing();
        COPPERBELL.intents.get(paid.paymentIntent()).status = "succeeded";
        assertThat(status(paid)).isEqualTo("paid");

        var lost = processing();
        COPPERBELL.intents.get(lost.paymentIntent()).status = "requires_payment_method";
        COPPERBELL.intents.get(lost.paymentIntent()).lastError = "not_received";
        var answer = http().send(HttpMethod.GET, "/orders/" + lost.id(), null);
        assertThat(answer.text("status")).isEqualTo("declined");
        assertThat(answer.text("declineCode")).isEqualTo("not_received");

        var neverSent = processing();
        COPPERBELL.intents.get(neverSent.paymentIntent()).status = "requires_payment_method";
        assertThat(status(neverSent)).isEqualTo("awaiting_card");
    }

    /** Its own charge may not have reached Copperbell yet: "awaiting a card" would be yesterday's news. */
    @Test
    void whileItsOwnChargeIsUnderWayTheShopDoesntAsk() {
        var order = processing();
        COPPERBELL.intents.get(order.paymentIntent()).status = "requires_payment_method";
        jdbc.sql("UPDATE charges SET ended_at = NULL, answer = NULL WHERE payment_intent = ?").param(order.paymentIntent()).update();

        assertThat(status(order)).isEqualTo("processing");
        jdbc.sql("UPDATE charges SET at = now() - interval '1 minute' WHERE payment_intent = ?").param(order.paymentIntent()).update();
        assertThat(status(order)).as("that process has died").isEqualTo("awaiting_card");
    }

    @Test
    void aRefusedChargeIsNoCharge() {
        var order = order();
        COPPERBELL.charges.add(StubCopperbell.problem(400, "invalid-request"));
        var refused = pay(order, "nonsense", key());
        assertThat(refused.text("status")).as("nobody declined a card").isEqualTo("awaiting_card");
        assertThat(refused.text("declineCode")).isNull();
        COPPERBELL.charges.add(StubCopperbell.problem(401, "nonce-reused"));
        assertThat(pay(order, "tok_1", key()).text("status")).isEqualTo("awaiting_card");
        COPPERBELL.charges.add(StubCopperbell.attempt("succeeded", null));
        assertThat(pay(order, "tok_2", key()).text("status")).isEqualTo("paid");

        var canceled = order();
        COPPERBELL.charges.add(StubCopperbell.problem(409, "payment-not-awaiting-card", "paymentStatus", "canceled"));
        assertThat(pay(canceled, "tok_1", key()).text("code")).isEqualTo("order-not-payable");
    }

    @Test
    void badRequests() {
        var order = order();
        for (var body : new String[] {"{}", "{\"token\":\"t\",\"idempotencyKey\":\"k\"}",
                "{\"token\":\"t\",\"idempotencyKey\":\"" + key() + "\",\"card\":{}}"}) {
            assertThat(http().send(HttpMethod.POST, "/orders/" + order.id() + "/pay", body).text("code"))
                    .isEqualTo("invalid-request");
        }
        assertThat(pay(new NewOrder("ord_000000000000000000000000", ""), "t", key()).text("code")).isEqualTo("not-found");
        assertThat(http().send(HttpMethod.GET, "/orders/x", null).status()).isEqualTo(404);
    }

    private NewOrder processing() {
        var order = order();
        COPPERBELL.charges.add(StubCopperbell.NO_ANSWER);
        pay(order, "tok_1", key());
        return order;
    }
}
