package com.engineeringwithspringboot.showcase.paymentsystem.shop;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.paymentsystem.shop.support.StubCopperbell;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

/** The shop believes a webhook once, and only if Copperbell signed it. */
class WebhooksTest extends ShopTest {

    @Test
    void theListIsTheNewestFiftyOldestFirst() {
        for (int i = 1; i <= 60; i++) {
            jdbc.sql("INSERT INTO webhook_calls (event_id, type, payment_intent, verified, repeat, answered) "
                    + "VALUES (?, 'x', 'pi_many', true, false, 200)").param("evt_" + i).update();
        }
        var ids = new java.util.ArrayList<String>();
        demo("/webhooks?paymentIntent=pi_many").body().get("items").forEach(call -> ids.add(call.get("eventId").asString()));

        assertThat(ids).hasSize(50).startsWith("evt_11").endsWith("evt_60");
        assertThat(demo("/webhooks").body().get("items")).hasSize(50);
    }

    @Test
    void aSignedEventIsAppliedOnceHoweverOftenItComes() {
        var order = processing();
        var id = eventId();
        var body = event(id, "succeeded", order.paymentIntent(), Instant.now(), null);

        assertThat(webhook(body).status()).isEqualTo(200);
        assertThat(stored(order)).isEqualTo("paid");
        assertThat(webhook(body).status()).as("a repeat is fine, and over").isEqualTo(200);

        var calls = calls(order);
        assertThat(calls).hasSize(2);
        assertThat(calls.get(0).propertyNames()).containsExactlyInAnyOrder("at", "eventId", "type", "paymentIntent",
                "verified", "repeat", "answered");
        assertThat(calls.get(0).get("repeat").asBoolean()).isFalse();
        assertThat(calls.get(0).get("eventId").asString()).isEqualTo(id);
        assertThat(calls.get(1).get("repeat").asBoolean()).isTrue();
        assertThat(calls).allSatisfy(call -> assertThat(call.get("verified").asBoolean()).isTrue());
    }

    @Test
    void theSameEventManyTimesAtOnceIsAcceptedOnce() throws Exception {
        var order = processing();
        var body = event(eventId(), "succeeded", order.paymentIntent(), Instant.now(), null);
        var start = new CountDownLatch(1);
        var answers = new ArrayList<Future<Integer>>();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 12; i++) {
                answers.add(executor.submit(() -> {
                    start.await();
                    return webhook(body).status();
                }));
            }
            start.countDown();
        }
        for (var answer : answers) {
            assertThat(answer.get()).isEqualTo(200);
        }
        assertThat(jdbc.sql("SELECT count(*) FROM webhook_calls WHERE payment_intent = ? AND NOT repeat")
                .param(order.paymentIntent()).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void aWrongOrOldSignatureChangesNothing() {
        var order = processing();
        var body = event(eventId(), "succeeded", order.paymentIntent(), Instant.now(), null);

        for (var answer : new com.engineeringwithspringboot.showcase.paymentsystem.shop.support.Http.Answer[] {
                webhook(body, Instant.now(), "whsec_someone_elses"),
                webhook(body, Instant.now().minusSeconds(302), StubCopperbell.WEBHOOK_SECRET),
                http().send(HttpMethod.POST, "/webhooks", body),
                http().send(HttpMethod.POST, "/webhooks", body, "Copperbell-Signature", "t=1,v1="),
                http().send(HttpMethod.POST, "/webhooks", body, "Copperbell-Signature", "nonsense")}) {
            assertThat(answer.status()).isEqualTo(400);
            assertThat(answer.text("code")).isEqualTo("invalid-request");
        }
        assertThat(stored(order)).isEqualTo("processing");
        assertThat(calls(order)).hasSize(5).allSatisfy(call -> {
            assertThat(call.get("verified").asBoolean()).isFalse();
            assertThat(call.get("answered").asInt()).isEqualTo(400);
        });
        assertThat(webhook(body).status()).as("the genuine one isn't taken for a repeat").isEqualTo(200);
        assertThat(stored(order)).isEqualTo("paid");
        assertThat(http().send(HttpMethod.POST, "/webhooks", "not json").status()).isEqualTo(400);
        assertThat(http().send(HttpMethod.POST, "/webhooks", null).status()).isEqualTo(400);
    }

    @Test
    void eventsComeInAnyOrder() {
        var order = order();
        COPPERBELL.charges.add(StubCopperbell.attempt("failed", "card_declined"));
        pay(order, "tok_1", key());
        var firstAttempt = Instant.now().minusSeconds(2);
        webhook(event(eventId(), "processing", order.paymentIntent(), firstAttempt, null));
        assertThat(stored(order)).as("processing, told late").isEqualTo("declined");

        COPPERBELL.charges.add(StubCopperbell.attempt("unknown", null));
        pay(order, "tok_2", key());
        webhook(event(eventId(), "payment_failed", order.paymentIntent(), firstAttempt, "card_declined"));
        assertThat(stored(order)).as("the first attempt's failure, during the second").isEqualTo("processing");

        webhook(event(eventId(), "succeeded", order.paymentIntent(), Instant.now(), null));
        webhook(event(eventId(), "payment_failed", order.paymentIntent(), Instant.now(), "card_declined"));
        assertThat(stored(order)).as("paid is final").isEqualTo("paid");
    }

    /** Events carry whole seconds. The first attempt's failure comes late, in the second in which the next one began. */
    @Test
    void anEventThatCouldBeAboutEitherAttemptDecidesNeither() {
        var order = order();
        COPPERBELL.charges.add(StubCopperbell.attempt("failed", "card_declined"));
        pay(order, "tok_1", key());
        COPPERBELL.charges.add(StubCopperbell.attempt("unknown", null));
        pay(order, "tok_2", key());
        var second = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        jdbc.sql("UPDATE orders SET attempt_started = ? WHERE id = ?")
                .params(java.sql.Timestamp.from(second.plusMillis(800)), order.id()).update();

        webhook(event(eventId(), "payment_failed", order.paymentIntent(), second, "card_declined"));
        assertThat(stored(order)).isEqualTo("processing");

        COPPERBELL.intents.get(order.paymentIntent()).status = "requires_payment_method";
        COPPERBELL.intents.get(order.paymentIntent()).lastError = "not_received";
        assertThat(status(order)).as("Copperbell is asked, and knows").isEqualTo("declined");
    }

    @Test
    void aFailureOfThisAttemptOffersAnotherCard() {
        var order = processing();

        webhook(event(eventId(), "payment_failed", order.paymentIntent(), Instant.now(), "not_received"));

        assertThat(stored(order)).isEqualTo("declined");
    }

    @Test
    void theShopCanBeUnavailable() {
        var order = processing();
        var body = event(eventId(), "succeeded", order.paymentIntent(), Instant.now(), null);
        assertThat(mode("unavailable").text("mode")).isEqualTo("unavailable");
        try {
            assertThat(webhook(body).status()).isEqualTo(503);
            assertThat(stored(order)).isEqualTo("processing");
        } finally {
            assertThat(mode("normal").text("mode")).isEqualTo("normal");
        }
        assertThat(webhook(body).status()).isEqualTo(200);
        assertThat(calls(order)).extracting(c -> c.get("answered").asInt()).containsExactly(503, 200);
        assertThat(calls(order).get(1).get("repeat").asBoolean()).as("it was never accepted").isFalse();
        assertThat(mode("broken").status()).isEqualTo(400);
    }

    private com.engineeringwithspringboot.showcase.paymentsystem.shop.support.Http.Answer mode(String mode) {
        return http().send(HttpMethod.PUT, "/demo/webhook-mode", "{\"mode\":\"" + mode + "\"}", "X-Caller-Token", GATEWAY);
    }

    private tools.jackson.databind.JsonNode calls(NewOrder order) {
        return demo("/webhooks?paymentIntent=" + order.paymentIntent()).body().get("items");
    }

    private NewOrder processing() {
        var order = order();
        COPPERBELL.charges.add(StubCopperbell.NO_ANSWER);
        pay(order, "tok_1", key());
        return order;
    }
}
