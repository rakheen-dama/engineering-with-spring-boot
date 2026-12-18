package com.engineeringwithspringboot.showcase.paymentsystem.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.paymentsystem.e2e.Copperbell.Service;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.stream.StreamSupport;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;

/**
 * The main flow once, through every service: a customer is declined, pays with another card, and the shop, the history
 * and the ledger hear of it. What goes wrong on the way is each service's tests' and the journeys' business (qa/).
 */
@ExtendWith(OutputCaptureExtension.class)
class MainFlowTest {

    private static final String DECLINED = "4000000000000002";
    private static final String CARD = "4539578763621486";       // passes the Luhn check; used nowhere else
    private static final List<String> TOPICS = List.of("payments.public.payment_intents", "payments.public.transactions");

    @Test
    void aCustomerPaysAndEveryoneHearsOfIt(CapturedOutput output) throws Exception {
        try (var copperbell = new Copperbell().start()) {
            var gateway = copperbell.url(Service.GATEWAY);
            var shop = copperbell.url(Service.SHOP);
            var customer = new Browser();
            await().atMost(Duration.ofMinutes(2)).until(() -> customer.get(gateway + "/api/system/health").path("status").asString().equals("UP"));

            var demo = Browser.signedIn(gateway, "demo");
            var operator = Browser.signedIn(gateway, "operator");
            // The shop registers its webhook endpoint in the background.
            await().until(() -> demo.get(gateway + "/api/webhook-endpoints").path("items").size() == 1);

            var order = customer.post(shop + "/orders", Map.of());
            var payment = order.path("paymentIntent").asString();
            assertThat(pay(customer, copperbell, order, DECLINED).path("status").asString()).isEqualTo("declined");
            assertThat(pay(customer, copperbell, order, CARD).path("status").asString()).isEqualTo("paid");

            var details = demo.get(gateway + "/api/payments/" + payment);
            assertThat(details.path("status").asString()).isEqualTo("succeeded");
            assertThat(texts(details.path("transactions"), "status")).containsExactly("failed", "succeeded");
            assertThat(operator.get(gateway + "/api/demo/network/authorizations?order=" + payment).path("approvals").asInt()).isEqualTo(1);

            await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
                assertThat(texts(demo.get(gateway + "/api/payments/" + payment + "/history").path("items"), "status"))
                        .containsExactly("requires_payment_method", "processing", "pending", "failed", "requires_payment_method",
                                "processing", "pending", "succeeded", "succeeded");
                var received = operator.get(gateway + "/api/demo/shop/webhooks?paymentIntent=" + payment).path("items");
                assertThat(texts(received, "type")).containsExactlyInAnyOrder("payment_intent.processing",
                        "payment_intent.payment_failed", "payment_intent.processing", "payment_intent.succeeded");
                assertThat(received).allMatch(call -> call.path("verified").asBoolean());
                assertThat(demo.get(gateway + "/api/balance").at("/available/0/amount").asLong()).isEqualTo(order.path("amount").asLong());
            });
            assertThat(operator.get(gateway + "/api/operator/ledger").path("totals")).isNotEmpty()
                    .allMatch(total -> total.path("amount").asLong() == 0);

            assertTheCardIsNowhere(copperbell, payment, output);
        }
    }

    private static JsonNode pay(Browser customer, Copperbell copperbell, JsonNode order, String card) {
        var token = customer.token(copperbell.url(Service.GATEWAY), card);
        return customer.post(copperbell.url(Service.SHOP) + "/orders/" + order.path("id").asString() + "/pay",
                Map.of("token", token, "idempotencyKey", UUID.randomUUID().toString()));
    }

    /** Databases, topics and logs; each search must find something it is known to contain. (The trace is J2's.) */
    private static void assertTheCardIsNowhere(Copperbell copperbell, String payment, CapturedOutput output) throws Exception {
        for (var database : List.of("payments", "reconciliation", "webhooks", "cardnetwork", "shop", "vault")) {
            var dump = copperbell.postgres.execInContainer("pg_dump", "-U", "postgres", "--data-only", "--inserts", database).getStdout();
            assertThat(dump).as(database).contains(database.equals("vault") ? CARD.substring(12) : payment);
            assertNoCard(database, dump);
        }
        for (var topic : TOPICS) {
            var records = everyRecord(copperbell, topic);
            assertThat(records).as(topic).contains(payment);
            assertNoCard(topic, records);
        }
        for (var service : Service.values()) {
            assertThat(output.getAll()).as("the logs").contains("[" + service.config + "]");
        }
        assertNoCard("the logs", output.getAll());
    }

    private static void assertNoCard(String where, String text) {
        for (var written : Set.of(CARD, CARD.replaceAll("(.{4})(?!$)", "$1 "), CARD.replaceAll("(.{4})(?!$)", "$1-"))) {
            assertThat(text.contains(written)).as("the card number in " + where).isFalse();
        }
    }

    private static String everyRecord(Copperbell copperbell, String topic) {
        var settings = new Properties();
        settings.put("bootstrap.servers", copperbell.kafka.getBootstrapServers());
        try (var consumer = new KafkaConsumer<>(settings, new StringDeserializer(), new StringDeserializer())) {
            var partitions = consumer.partitionsFor(topic).stream().map(p -> new TopicPartition(topic, p.partition())).toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            var ends = consumer.endOffsets(partitions);
            var all = new StringBuilder();
            while (partitions.stream().anyMatch(p -> consumer.position(p) < ends.get(p))) {
                consumer.poll(Duration.ofMillis(200)).forEach(record -> all.append(record.key()).append(record.value()).append('\n'));
            }
            return all.toString();
        }
    }

    private static List<String> texts(JsonNode items, String field) {
        return StreamSupport.stream(items.spliterator(), false).map(item -> item.path(field).asString()).toList();
    }
}
