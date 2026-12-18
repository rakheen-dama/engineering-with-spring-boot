package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.inquiry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.Changes.Charge;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.IntegrationTest;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class InquiryTest extends IntegrationTest {

    private static final Instant LONG_AGO = Instant.parse("2026-01-10T10:00:00Z");      // so the first question is due

    @Autowired
    Inquiries inquiries;
    @Autowired
    Inquirer inquirer;

    @Test
    void anApprovedChargeIsSettledInItsOwnTrace() {
        var charge = unknown("approved");

        awaitState(charge, "resolved approved 1");

        assertThat(OUTSIDE.asked(charge.reference())).containsExactly("network inquiry", "payments resolution");
        var resolution = OUTSIDE.resolution(charge.reference());
        assertThat(resolution.path("status").asString()).isEqualTo("succeeded");
        assertThat(resolution.path("resolvedBy").asString()).isEqualTo("inquiry");
        assertThat(resolution.path("authCode").asString()).isEqualTo("014467");
        assertThat(resolution.path("last4").asString()).isEqualTo("4242");
        assertThat(OUTSIDE.calls.stream().filter(c -> charge.reference().equals(c.reference())))
                .allSatisfy(c -> assertThat(c.traceparent()).startsWith("00-4bf92f3577b34da6a3ce929d0e0e4736-"))
                .extracting(c -> c.token()).containsExactly("test-token-reconciliation_to_network",
                        "test-token-reconciliation_to_payments");
        assertThat(fact(charge)).isEqualTo("the network said approved, on try 1 of 8");
    }

    @Test
    void aDeclinedChargeFailsWithTheNetworksCode() {
        var charge = unknown("declined");
        awaitState(charge, "resolved declined 1");
        assertThat(OUTSIDE.resolution(charge.reference()).path("declineCode").asString()).isEqualTo("card_declined");
        assertThat(OUTSIDE.charges.get(charge.reference()).status()).isEqualTo("failed");
    }

    @Test
    void aChargeTheNetworkNeverReceivedIsReversedThereBeforeItIsFailed() {
        var charge = unknown(null);
        awaitState(charge, "resolved not_received 1");
        assertThat(OUTSIDE.asked(charge.reference()))
                .containsExactly("network inquiry", "network reversal", "payments resolution");
        assertThat(OUTSIDE.resolution(charge.reference()).path("declineCode").asString()).isEqualTo("not_received");
    }

    @Test
    void theFirstQuestionWaitsTenSecondsFromWhenTheChargeBecameUnknown() {
        var charge = charge(2499, Instant.now());
        atPaymentService(charge, "unknown");
        var since = Instant.now();
        awaitRecorded(charge.reference(), publishTransaction(charge, "unknown", "u", since));

        assertThat(jdbc.sql("SELECT next_at FROM inquiries WHERE reference = ?").param(charge.reference())
                .query(java.sql.Timestamp.class).single().toInstant()).isEqualTo(Instant.ofEpochMilli(since.toEpochMilli()).plusSeconds(10));
        assertThat(OUTSIDE.asked(charge.reference())).isEmpty();
        assertThat(fact(charge)).matches("no answer yet: asking the network at \\d\\d:\\d\\d:\\d\\d \\(try 1 of 8\\)");
        assertThat(items(asOperator("/operator/inquiries"))).filteredOn(i -> i.path("reference").asString().equals(charge.reference()))
                .singleElement().satisfies(i -> {
                    assertThat(i.path("state").asString()).isEqualTo("open");
                    assertThat(i.path("attempts").asInt()).isZero();
                    assertThat(i.path("maxAttempts").asInt()).isEqualTo(8);
                    assertThat(i.path("nextAt").isString()).isTrue();
                });
    }

    @Test
    void severalInstancesAtOnceAskEachQuestionOnce() throws Exception {
        for (int round = 0; round < 10; round++) {
            var charges = new Charge[8];
            for (int i = 0; i < charges.length; i++) {
                charges[i] = charge(2499, LONG_AGO);
                atPaymentService(charges[i], "unknown");
                OUTSIDE.authorizations.put(charges[i].reference(), "approved");
            }
            var go = new CountDownLatch(1);
            try (var instances = Executors.newVirtualThreadPerTaskExecutor()) {
                for (int i = 0; i < 4; i++) {                           // and the context's own, every 100 ms
                    instances.submit(() -> {
                        go.await();
                        inquirer.poll();
                        return null;
                    });
                }
                jdbc.sql("INSERT INTO inquiries (reference, payment_intent_id, merchant_id, amount, currency, next_at) "
                        + "SELECT r, 'pi_x', 'm_x', 2499, 'usd', now() FROM unnest(?::text[]) r")
                        .param(java.util.Arrays.stream(charges).map(Charge::reference).toArray(String[]::new)).update();
                go.countDown();
            }
            for (var charge : charges) {
                awaitState(charge, "resolved approved 1");
                assertThat(OUTSIDE.asked(charge.reference())).containsExactly("network inquiry", "payments resolution");
            }
        }
    }

    @Test
    void aProcessThatDiedBetweenTheNetworksAnswerAndSettlingLeavesItToTheNextTry() {
        var charge = claimedByAnotherInstance("approved");      // it heard "approved", and was killed
        await().during(Duration.ofMillis(500)).atMost(Duration.ofSeconds(2)).untilAsserted(() ->
                assertThat(OUTSIDE.asked(charge.charge().reference())).as("the lease still protects it").isEmpty());

        leaseRunsOut(charge.charge());

        awaitState(charge.charge(), "resolved approved 2");
        assertThat(OUTSIDE.charges.get(charge.charge().reference()).status()).isEqualTo("succeeded");
        assertThat(OUTSIDE.asked(charge.charge().reference())).containsExactly("network inquiry", "payments resolution");
    }

    @Test
    void anInstanceThatComesBackAfterItsLeaseWritesNothing() {
        var late = claimedByAnotherInstance("approved");
        leaseRunsOut(late.charge());
        awaitState(late.charge(), "resolved approved 2");

        inquiries.failed(late.claim(), "the card network did not answer");
        inquiries.resolved(late.claim(), "declined");

        assertThat(state(late.charge())).isEqualTo("resolved approved 2");
    }

    @Test
    void aChargeThatWasSettledTheOtherWayMeanwhileIsADiscrepancyAndStaysAsItIs() {
        var charge = charge(2499, LONG_AGO);
        OUTSIDE.authorizations.put(charge.reference(), "approved");
        atPaymentService(charge, "failed");
        awaitRecorded(charge.reference(), publishTransaction(charge, "unknown", "u", LONG_AGO));

        awaitState(charge, "resolved already_settled 1");

        assertThat(OUTSIDE.charges.get(charge.reference()).status()).isEqualTo("failed");
        assertThat(items(asOperator("/operator/discrepancies?limit=100")))
                .filteredOn(d -> d.path("reference").asString().equals(charge.reference())).singleElement().satisfies(d -> {
                    assertThat(d.path("kind").asString()).isEqualTo("settled_differently");
                    assertThat(d.path("ours").toString()).isEqualTo("{\"status\":\"failed\",\"amount\":2499,\"currency\":\"usd\"}");
                    assertThat(d.path("theirs").path("status").asString()).isEqualTo("approved");
                    assertThat(d.path("paymentIntent").asString()).isEqualTo(charge.paymentIntent());
                });
    }

    @Test
    void withoutAnAnswerItIsAskedAgainTwiceAsLateEachTimeAndGivenUpAfterEightTries() {
        var charge = charge(2499, LONG_AGO);
        OUTSIDE.silent.add(charge.reference());
        atPaymentService(charge, "unknown");
        awaitRecorded(charge.reference(), publishTransaction(charge, "unknown", "u", LONG_AGO));

        for (int attempt = 1, wait = 5; attempt < 8; attempt++, wait *= 2) {
            awaitState(charge, "open the card network answered 500 " + attempt);
            awaitNobodyAsking(charge);     // a try counts once claimed, next to the result of the one before
            assertThat(jdbc.sql("SELECT extract(epoch FROM next_at - now()) FROM inquiries WHERE reference = ?")
                    .param(charge.reference()).query(Double.class).single()).isBetween(wait - 3.0, (double) wait);
            jdbc.sql("UPDATE inquiries SET next_at = now() WHERE reference = ?").param(charge.reference()).update();
        }
        awaitState(charge, "gave_up the card network answered 500 8");
        assertThat(OUTSIDE.charges.get(charge.reference()).status()).as("nobody knows").isEqualTo("unknown");
        assertThat(fact(charge)).isEqualTo("no answer after 8 tries: left for the settlement file");
    }

    @Test
    void aNetworkThatAnswersAfterTheDeadlineHasNotAnswered() {
        var charge = charge(2499, LONG_AGO);
        OUTSIDE.slow.add(charge.reference());
        OUTSIDE.authorizations.put(charge.reference(), "approved");
        atPaymentService(charge, "unknown");
        awaitRecorded(charge.reference(), publishTransaction(charge, "unknown", "u", LONG_AGO));

        awaitState(charge, "open the card network did not answer 1");
        assertThat(OUTSIDE.asked(charge.reference())).containsExactly("network inquiry");

        awaitState(charge, "resolved approved 2");
    }

    private Charge unknown(String atTheNetwork) {
        var charge = charge(2499, LONG_AGO);
        if (atTheNetwork != null) {
            OUTSIDE.authorizations.put(charge.reference(), atTheNetwork);
        }
        atPaymentService(charge, "unknown");
        publishTransaction(charge, "unknown", "u", LONG_AGO);
        return charge;
    }

    private record Claimed(Charge charge, Inquiries.Claim claim) {
    }

    /** An inquiry on its first try in an instance that isn't this one, and that will never finish it. */
    private Claimed claimedByAnotherInstance(String atTheNetwork) {
        var charge = charge(2499, LONG_AGO);
        OUTSIDE.authorizations.put(charge.reference(), atTheNetwork);
        atPaymentService(charge, "unknown");
        long id = jdbc.sql("""
                INSERT INTO inquiries (reference, payment_intent_id, merchant_id, amount, currency, next_at, attempts, leased_until)
                VALUES (?, ?, ?, 2499, 'usd', now(), 1, now() + interval '30 seconds') RETURNING id""")
                .params(charge.reference(), charge.paymentIntent(), charge.merchantId()).query(Long.class).single();
        return new Claimed(charge, new Inquiries.Claim(id, charge.reference(), charge.paymentIntent(),
                charge.merchantId(), 2499, "usd", null, 1));
    }

    private void leaseRunsOut(Charge charge) {
        jdbc.sql("UPDATE inquiries SET leased_until = now() WHERE reference = ?").param(charge.reference()).update();
    }

    private void awaitState(Charge charge, String expected) {
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(20))
                .untilAsserted(() -> assertThat(state(charge)).isEqualTo(expected));
    }

    private void awaitNobodyAsking(Charge charge) {
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(20))
                .until(() -> jdbc.sql("SELECT leased_until IS NULL FROM inquiries WHERE reference = ?")
                        .param(charge.reference()).query(Boolean.class).single());
    }

    /** "state result attempts" */
    private String state(Charge charge) {
        return jdbc.sql("SELECT state || ' ' || coalesce(result, '-') || ' ' || attempts FROM inquiries WHERE reference = ?")
                .param(charge.reference()).query(String.class).optional().orElse("none");
    }

    private String fact(Charge charge) {
        return asMerchant(charge.merchantId(), "/v1/payment-intents/" + charge.paymentIntent() + "/history").body()
                .path("facts").get(0).path("text").asString();
    }
}
