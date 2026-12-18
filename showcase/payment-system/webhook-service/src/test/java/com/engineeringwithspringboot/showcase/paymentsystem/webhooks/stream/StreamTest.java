package com.engineeringwithspringboot.showcase.paymentsystem.webhooks.stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.ServiceTest;
import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.endpoints.Endpoints;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.node.ObjectNode;

/** From the change stream to stored deliveries: the contracts' recorded change, through a real Kafka. */
class StreamTest extends ServiceTest {

    private static final String GROUP = "webhook-service";
    private static final AtomicLong LSN = new AtomicLong(52_758_000);

    @Autowired
    KafkaListenerEndpointRegistry listeners;
    @Autowired
    TransactionTemplate transaction;
    @Autowired
    FanOut fanOut;
    @Autowired
    Endpoints endpoints;

    private final String merchant = newMerchant();
    private final String payment = newPayment();
    private final KafkaProducer<String, String> producer = new KafkaProducer<>(
            Map.of("bootstrap.servers", KAFKA.getBootstrapServers()), new StringSerializer(), new StringSerializer());

    @AfterEach
    void close() {
        producer.close();
    }

    @Test
    void theBodyIsTheContractsWorkedExampleByteForByte() {
        var vector = json.readTree(Path.of("../contracts/vectors/webhook-signature.json"));
        var change = change("pi_0123456789abcdefABCDEFgh", "processing", "succeeded", null);
        ((ObjectNode) change.path("source")).put("lsn", 52758656L).put("ts_ms", 1797580801480L);

        var parsed = IntentChange.parse(json, change.toString());
        var event = WebhookEvent.of(parsed, parsed.eventType());

        assertThat(event.id()).isEqualTo(vector.path("eventId").asString());
        assertThat(json.writeValueAsString(event)).isEqualTo(vector.path("body").asString());
    }

    @Test
    void eachStatusChangeIsToldOnceToEachEndpoint() {
        register(merchant, shopUrl("/a-" + merchant));
        register(merchant, shopUrl("/b-" + merchant));
        register(newMerchant(), shopUrl("/c-" + merchant));

        send(change(payment, null, "requires_payment_method", null));                     // created: nothing to tell
        send(change(payment, "requires_payment_method", "processing", null));
        send(change(payment, "processing", "requires_payment_method", "card_declined"));
        send(change(payment, "requires_payment_method", "requires_payment_method", "card_declined"));   // same status
        send(change(payment, "requires_payment_method", "processing", "card_declined"));
        send(change(payment, "processing", "succeeded", null));
        var snapshot = change(payment, null, "succeeded", null);
        send(snapshot.put("op", "r"));                                                   // what was told is unknown
        send(change(payment, "succeeded", "succeeded", null).put("op", "d").putNull("after"));
        producer.send(new ProducerRecord<>(TOPIC, key(payment), null));                  // a tombstone
        var canceled = newPayment();
        send(change(canceled, "requires_payment_method", "canceled", null));
        awaitConsumed();

        var about = get(merchant, "/dashboard/payments/" + payment + "/webhooks").path("items");
        assertThat(about.values()).extracting(d -> d.path("type").asString()).containsExactly(
                "payment_intent.processing", "payment_intent.processing",
                "payment_intent.payment_failed", "payment_intent.payment_failed",
                "payment_intent.processing", "payment_intent.processing",
                "payment_intent.succeeded", "payment_intent.succeeded");
        assertThat(get(merchant, "/dashboard/payments/" + canceled + "/webhooks").path("items").values())
                .extracting(d -> d.path("type").asString()).containsOnly("payment_intent.canceled").hasSize(2);

        await().atMost(Duration.ofSeconds(10)).until(() -> SHOP.received("/a-" + merchant).size() == 5);
        var bodies = SHOP.received("/a-" + merchant).stream().map(r -> json.readTree(r.body())).toList();
        for (var body : bodies) {
            var failed = body.path("type").asString().equals("payment_intent.payment_failed");
            var lastError = body.path("data").path("object").path("lastError");
            assertThat(failed ? lastError.asString().equals("card_declined") : lastError.isNull()).as(body.toString()).isTrue();
        }
        assertThat(SHOP.received("/c-" + merchant)).isEmpty();
    }

    @Test
    void readingTheStreamAgainFromItsStartTellsNobodyAnythingNew() throws Exception {
        register(merchant, shopUrl("/replay-" + merchant));
        send(change(payment, "requires_payment_method", "processing", null));
        send(change(payment, "processing", "succeeded", null));
        awaitConsumed();
        await().atMost(Duration.ofSeconds(10)).until(() -> SHOP.received("/replay-" + merchant).size() == 2);
        register(merchant, shopUrl("/newcomer-" + merchant));       // registered after these changes were dealt with
        var before = allDeliveries();

        rewindToTheStart();
        awaitConsumed();

        assertThat(allDeliveries()).isEqualTo(before);
        assertThat(SHOP.received("/replay-" + merchant)).hasSize(2);
        assertThat(SHOP.received("/newcomer-" + merchant)).isEmpty();
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void aRecordThatCannotBeReadIsPassedOverAndNamed(CapturedOutput output) {
        register(merchant, shopUrl("/after-" + merchant));
        var withoutId = change(payment, "processing", "succeeded", null);
        ((ObjectNode) withoutId.path("after")).remove("id");
        for (var bad : List.of("not json, sentinel-4711", "null", "{}", "[1]", withoutId.toString(),
                change(payment, "processing", "refunded", null).toString())) {
            producer.send(new ProducerRecord<>(TOPIC, key(payment), bad));
        }
        send(change(payment, "processing", "succeeded", null));     // same key, so behind them in the same partition

        await().atMost(Duration.ofSeconds(15)).until(() -> SHOP.received("/after-" + merchant).size() == 1);
        assertThat(output.getAll()).contains("change passed over, merchants are not told: " + TOPIC + "-")
                .contains("after.id is missing").doesNotContain("sentinel-4711");
    }

    @Test
    void aChangeWaitsForTheDatabaseRatherThanGettingLost() throws Exception {
        register(merchant, shopUrl("/wait-" + merchant));
        transaction.executeWithoutResult(tx -> {
            jdbc.sql("LOCK TABLE events IN ACCESS EXCLUSIVE MODE").update();
            send(change(payment, "processing", "succeeded", null));
            sleep(4000);                                            // longer than the lock timeout: the first try fails
        });
        await().atMost(Duration.ofSeconds(15)).until(() -> SHOP.received("/wait-" + merchant).size() == 1);
    }

    @Test
    void anEndpointDeletedDuringAFanOutIsLeftWithNothingPending() throws Exception {
        workers.stop();
        try (var other = Executors.newVirtualThreadPerTaskExecutor()) {
            var id = register(merchant, shopUrl("/gone")).path("id").asString();
            var parsed = IntentChange.parse(json, change(payment, "processing", "succeeded", null).toString());
            var event = WebhookEvent.of(parsed, parsed.eventType());
            var deleted = transaction.execute(tx -> {
                fanOut.store(event, "{}", merchant, null);
                var deletion = other.submit(() -> endpoints.delete(merchant, id));
                catchThrowable(() -> deletion.get(700, TimeUnit.MILLISECONDS));   // it waits for this transaction
                return deletion;
            });
            deleted.get(5, TimeUnit.SECONDS);
            assertThat(jdbc.sql("SELECT status FROM deliveries WHERE endpoint_id = :id").param("id", id)
                    .query(String.class).list()).containsExactly("failed");
        } finally {
            workers.start();
        }
    }

    /** The recorded change of contracts/events/examples, turned into another one of the same shape. */
    private ObjectNode change(String paymentId, String from, String to, String lastError) {
        var change = (ObjectNode) json.readTree(Path.of("../contracts/events/examples/change-intent-created.json"));
        var after = ((ObjectNode) change.path("after")).put("id", paymentId).put("merchant_id", merchant)
                .put("status", to).put("last_error", lastError);
        if (from != null) {
            change.put("op", "u").set("before", after.deepCopy().put("status", from));
        }
        ((ObjectNode) change.path("source")).put("lsn", LSN.addAndGet(160));
        return change;
    }

    private void send(ObjectNode change) {
        producer.send(new ProducerRecord<>(TOPIC, key(change.path("before").path("id")
                .asString(change.path("after").path("id").asString(payment))), change.toString()));
        producer.flush();
    }

    private static String key(String paymentId) {
        return "{\"id\":\"" + paymentId + "\"}";
    }

    private List<Map<String, Object>> allDeliveries() {
        return jdbc.sql("SELECT id, event_id, endpoint_id FROM deliveries ORDER BY id").query().listOfRows();
    }

    /** Until the group has committed every record there is. */
    private void awaitConsumed() {
        producer.flush();
        try (var admin = admin()) {
            var partitions = List.of(new TopicPartition(TOPIC, 0), new TopicPartition(TOPIC, 1), new TopicPartition(TOPIC, 2));
            await().atMost(Duration.ofSeconds(40)).pollInterval(Duration.ofMillis(100)).until(() -> {
                var committed = admin.listConsumerGroupOffsets(GROUP).partitionsToOffsetAndMetadata().get();
                for (var partition : partitions) {
                    long end = admin.listOffsets(Map.of(partition, OffsetSpec.latest())).partitionResult(partition).get().offset();
                    var at = committed.get(partition);
                    if (end > 0 && (at == null || at.offset() < end)) {
                        return false;
                    }
                }
                return true;
            });
        }
    }

    private void rewindToTheStart() {
        listeners.stop();
        try (var admin = admin()) {
            await().atMost(Duration.ofSeconds(20)).ignoreExceptions().until(() -> {
                admin.deleteConsumerGroups(List.of(GROUP)).all().get();        // refused while it has members
                return true;
            });
        }
        listeners.start();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
