package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.Changes;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.IntegrationTest;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.node.ObjectNode;

class ChangeStreamTest extends IntegrationTest {

    private static final String GROUP = "reconciliation-service";

    @Autowired
    KafkaListenerEndpointRegistry listeners;
    @Autowired
    TransactionTemplate transactions;

    @Test
    void theRecordedChangesBecomeThePaymentsHistory() {
        var payment = "pi_0123456789abcdefABCDEFgh";
        publish(INTENTS, payment, Changes.recorded("change-intent-created"));
        publish(TRANSACTIONS, payment, Changes.recorded("change-transaction-succeeded"));
        awaitRecorded(payment, 52758000);
        awaitRecorded("tx_0123456789abcdefABCDEFgh", 52758912);

        var history = asMerchant("m_demo", "/v1/payment-intents/" + payment + "/history");

        assertThat(items(history)).extracting(i -> i.path("entity").asString() + " " + i.path("op").asString() + " "
                        + i.path("status").asString() + " " + i.path("lsn").asString() + " " + i.path("committedAt").asString())
                .containsExactly("payment_intent c requires_payment_method 52758000 2026-12-18T08:00:00.480Z",
                        "transaction u succeeded 52758912 2026-12-18T08:00:00.480Z");
        assertThat(items(history).getFirst().path("lsn").isString()).isTrue();
        assertThat(history.body().path("facts").valueStream().map(f -> f.path("key").asString()))
                .containsExactly("journal-posted", "history-lag");
        assertThat(history.body().path("facts").get(0).path("text").asString())
                .matches("journal \\d+: \\+24\\.99 network receivable, −24\\.99 merchant payable, sum 0");
        assertThat(asMerchant("m_demo", "/dashboard/payments/" + payment + "/history").body()).isEqualTo(history.body());

        var others = asMerchant("m_other", "/v1/payment-intents/" + payment + "/history");
        assertThat(others.body().toString()).isEqualTo("{\"items\":[],\"facts\":[]}");
    }

    @Test
    void changesOfTheTwoTopicsMayArriveInAnyOrder() {
        var charge = charge(2499, Instant.parse("2026-02-01T10:00:00Z"));
        var at = charge.createdAt();
        long created = Changes.nextLsn(), processing = Changes.nextLsn(), pending = Changes.nextLsn(),
                paid = Changes.nextLsn(), succeeded = Changes.nextLsn();

        publish(TRANSACTIONS, charge.paymentIntent(), Changes.transaction(charge, "pending", "c", pending, at).toString());
        publish(TRANSACTIONS, charge.paymentIntent(), Changes.transaction(charge, "succeeded", "u", paid, at.plusSeconds(1)).toString());
        awaitRecorded(charge.reference(), paid);
        assertThat(balance(charge.merchantId())).isEqualTo("[{\"currency\":\"usd\",\"amount\":2499}]");

        publish(INTENTS, charge.paymentIntent(), Changes.intent(charge, "requires_payment_method", "c", created, at).toString());
        publish(INTENTS, charge.paymentIntent(), Changes.intent(charge, "processing", "u", processing, at).toString());
        publish(INTENTS, charge.paymentIntent(), Changes.intent(charge, "succeeded", "u", succeeded, at.plusSeconds(1)).toString());
        awaitRecorded(charge.paymentIntent(), succeeded);

        assertThat(items(asMerchant(charge.merchantId(), "/v1/payment-intents/" + charge.paymentIntent() + "/history")))
                .extracting(i -> i.path("entity").asString() + " " + i.path("status").asString())
                .containsExactly("payment_intent requires_payment_method", "payment_intent processing",
                        "transaction pending", "transaction succeeded", "payment_intent succeeded");
        assertThat(balance(charge.merchantId())).isEqualTo("[{\"currency\":\"usd\",\"amount\":2499}]");
    }

    @Test
    void anOldChangeDeliveredAgainDoesNotTakeTheChargeBack() {
        var charge = charge(700, Instant.parse("2026-02-02T10:00:00Z"));
        long pending = Changes.nextLsn(), paid = Changes.nextLsn();
        var first = Changes.transaction(charge, "pending", "c", pending, charge.createdAt()).toString();
        publish(TRANSACTIONS, charge.paymentIntent(), first);
        publish(TRANSACTIONS, charge.paymentIntent(), Changes.transaction(charge, "succeeded", "u", paid, charge.createdAt()).toString());
        publish(TRANSACTIONS, charge.paymentIntent(), first);
        long later = publishTransaction(charge, "succeeded", "u", charge.createdAt());      // behind it in the partition
        awaitRecorded(charge.reference(), later);

        assertThat(text("SELECT status FROM charges WHERE reference = ?", charge.reference())).isEqualTo("succeeded");
        assertThat(count("SELECT count(*) FROM history WHERE entity_id = ?", charge.reference())).isEqualTo(3);
        assertThat(count("SELECT count(*) FROM journals WHERE reference = ?", charge.reference())).isOne();
    }

    @Test
    void aSnapshotsReadsCatchUpWhatTheStreamMissed() {
        var paid = charge(500, Instant.parse("2026-02-03T10:00:00Z"));
        var unknown = charge(600, Instant.parse("2026-02-03T10:00:00Z"));
        OUTSIDE.authorizations.put(unknown.reference(), "approved");
        atPaymentService(unknown, "unknown");

        awaitRecorded(paid.reference(), publishTransaction(paid, "succeeded", "r", paid.createdAt()));
        awaitRecorded(unknown.reference(), publishTransaction(unknown, "unknown", "r", unknown.createdAt()));

        assertThat(balance(paid.merchantId())).isEqualTo("[{\"currency\":\"usd\",\"amount\":500}]");
        assertThat(text("SELECT op FROM history WHERE entity_id = ?", paid.reference())).isEqualTo("r");
        await().untilAsserted(() -> assertThat(OUTSIDE.charges.get(unknown.reference()).status()).isEqualTo("succeeded"));
    }

    @Test
    void aDeleteIsRecordedAndItsTombstoneSkipped() {
        var charge = charge(800, Instant.parse("2026-02-04T10:00:00Z"));
        long lsn = Changes.nextLsn();
        publish(INTENTS, charge.paymentIntent(), Changes.intent(charge, "canceled", "d", lsn, charge.createdAt()).toString());
        publish(INTENTS, charge.paymentIntent(), null);
        awaitRecorded(charge.paymentIntent(), lsn);

        assertThat(items(asMerchant(charge.merchantId(), "/v1/payment-intents/" + charge.paymentIntent() + "/history")))
                .singleElement().satisfies(i -> {
                    assertThat(i.path("op").asString()).isEqualTo("d");
                    assertThat(i.path("status").isNull()).isTrue();
                });
    }

    @Test
    void recordsThatCanNotBeUsedArePutAsideAndThePartitionMovesOn() {
        var charge = charge(900, Instant.parse("2026-02-05T10:00:00Z"));
        var key = charge.paymentIntent();
        var withoutAmount = Changes.transaction(charge, "succeeded", "u", Changes.nextLsn(), charge.createdAt());
        ((ObjectNode) withoutAmount.get("after")).remove("amount");
        var refusedByPostgres = Changes.transaction(charge, "succeeded", "x", Changes.nextLsn(), charge.createdAt());

        publish(TRANSACTIONS, key, "{not json");
        publish(TRANSACTIONS, key, withoutAmount.toString());
        publish(TRANSACTIONS, key, refusedByPostgres.toString());
        awaitRecorded(charge.reference(), publishTransaction(charge, "succeeded", "u", charge.createdAt()));

        assertThat(jdbc.sql("SELECT error FROM unusable_records WHERE convert_from(record_key, 'UTF8') LIKE ? ORDER BY kafka_offset")
                .param("%" + key + "%").query(String.class).list())
                .hasSize(3).startsWith("not JSON", "no whole number in amount");
        assertThat(count("SELECT count(*) FROM history WHERE entity_id = ?", charge.reference())).isOne();
        assertThat(balance(charge.merchantId())).isEqualTo("[{\"currency\":\"usd\",\"amount\":900}]");
    }

    /** Longer than the tries any other failure gets: 4, each a lock timeout of 3 s and a second's pause. */
    @Test
    void aDatabaseThatStallsForLongLosesNoChange() {
        var charge = charge(950, Instant.parse("2026-02-07T10:00:00Z"));
        long[] lsn = new long[1];
        transactions.executeWithoutResult(t -> {
            jdbc.sql("SET LOCAL statement_timeout = 0").update();
            jdbc.sql("LOCK TABLE history IN ACCESS EXCLUSIVE MODE").update();
            lsn[0] = publishTransaction(charge, "succeeded", "c", charge.createdAt());
            for (int i = 0; i < 4; i++) {
                jdbc.sql("SELECT 1 FROM pg_sleep(5)").query(Integer.class).single();        // under the socket timeout
            }
        });
        awaitRecorded(charge.reference(), lsn[0]);
        assertThat(balance(charge.merchantId())).isEqualTo("[{\"currency\":\"usd\",\"amount\":950}]");
        assertThat(count("SELECT count(*) FROM unusable_records WHERE convert_from(record_key, 'UTF8') LIKE ?",
                "%" + charge.paymentIntent() + "%")).isZero();
    }

    @Test
    void readingBothTopicsAgainFromTheStartChangesNothing() throws Exception {
        for (int i = 1; i <= 3; i++) {
            var charge = charge(100 * i, Instant.parse("2026-02-06T10:00:00Z"));
            publish(INTENTS, charge.paymentIntent(), Changes.intent(charge, "processing", "u", Changes.nextLsn(), charge.createdAt()).toString());
            publishTransaction(charge, "pending", "c", charge.createdAt());
            publishTransaction(charge, i == 3 ? "failed" : "succeeded", "u", charge.createdAt());
        }
        awaitCaughtUp();
        var before = everything();

        var container = listeners.getListenerContainer(ChangeStream.LISTENER);
        container.stop();
        try (var admin = admin()) {
            var start = new HashMap<TopicPartition, OffsetAndMetadata>();
            partitions().forEach(p -> start.put(p, new OffsetAndMetadata(0)));
            await().ignoreExceptions().until(() -> {                   // refused until the members have left the group
                admin.alterConsumerGroupOffsets(GROUP, start).all().get();
                return true;
            });
        }
        container.start();
        awaitCaughtUp();

        assertThat(everything()).isEqualTo(before);
        assertThat(before.get("journals")).isNotEqualTo("null");
    }

    private String balance(String merchantId) {
        return asMerchant(merchantId, "/v1/balance").body().path("available").toString();
    }

    /** History, journals, entries and our copies, row by row, recorded-at times and journal numbers included. */
    private Map<String, String> everything() {
        var tables = new HashMap<String, String>();
        for (var table : List.of("history", "journals", "entries", "charges", "unusable_records")) {
            tables.put(table, text("SELECT md5(string_agg(t::text, '|' ORDER BY t::text)) || ' ' || count(*) FROM " + table + " t"));
        }
        return tables;
    }

    private static List<TopicPartition> partitions() {
        return List.of(INTENTS, TRANSACTIONS).stream()
                .flatMap(t -> List.of(0, 1, 2).stream().map(p -> new TopicPartition(t, p))).toList();
    }

    private static void awaitCaughtUp() {
        await().atMost(Duration.ofSeconds(40)).ignoreExceptions().until(() -> {
            try (var admin = admin()) {
                var latest = new HashMap<TopicPartition, OffsetSpec>();
                partitions().forEach(p -> latest.put(p, OffsetSpec.latest()));
                var ends = admin.listOffsets(latest).all().get();
                var read = admin.listConsumerGroupOffsets(GROUP).partitionsToOffsetAndMetadata().get();
                return partitions().stream().allMatch(p -> ends.get(p).offset()
                        == (read.get(p) == null ? 0 : read.get(p).offset()));
            }
        });
    }
}
