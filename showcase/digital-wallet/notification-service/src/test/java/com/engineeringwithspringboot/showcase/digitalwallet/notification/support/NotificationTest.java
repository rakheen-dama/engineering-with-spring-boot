package com.engineeringwithspringboot.showcase.digitalwallet.notification.support;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The service as it runs, with its own database and a real Kafka. Tests share it and use people of their own. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=notification-service", "management.server.port=0", "management.tracing.export.enabled=false",
        "LOG_FORMAT=", "NOTIFICATION_DB_PASSWORD=" + Postgres.PASSWORD, "spring.datasource.hikari.connection-timeout=250",
        "GATEWAY_TO_NOTIFICATION_TOKEN=" + NotificationTest.GATEWAY, "notification.topic.declare-every=200ms"})
public abstract class NotificationTest {

    static final String GATEWAY = "test-token-gateway-to-notification";
    protected static final String TOPIC = "wallet.movements";
    protected static final String DEAD_LETTERS = "wallet.movements.dlt";
    private static final String GROUP = "notification-service";

    // As compose has it: a topic exists only once somebody declares it.
    protected static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.4.0")
            .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false");
    private static final KafkaProducer<byte[], byte[]> PRODUCER;

    static {
        KAFKA.start();
        PRODUCER = new KafkaProducer<>(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()),
                new ByteArraySerializer(), new ByteArraySerializer());
    }

    @DynamicPropertySource
    static void infra(DynamicPropertyRegistry registry) {
        registry.add("NOTIFICATION_DB_URL", () -> Postgres.url("notification"));
        registry.add("KAFKA_BOOTSTRAP_SERVERS", KAFKA::getBootstrapServers);
    }

    @LocalServerPort
    int port;
    @Autowired
    protected JdbcClient db;
    @Autowired
    protected JsonMapper json;
    @Autowired
    KafkaListenerEndpointRegistry listeners;

    protected static String newUser() {
        return "usr_" + random24();
    }

    protected static String random24() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 24);
    }

    /** A payment from Ada, as wallet-service writes it. */
    protected static String paid(String movementId, String userId, long amount, Instant at) {
        return """
                {"movementId":"%s","kind":"transfer","userId":"%s","amount":%d,"payer":{"handle":"ada","name":"Ada"},\
                "note":null,"reference":null,"occurredAt":"%s","addedLater":true}""".formatted(movementId, userId, amount, at);
    }

    protected static void send(String key, String value) {
        send(key, value == null ? null : value.getBytes(UTF_8));
    }

    protected static void send(String key, byte[] value) {
        PRODUCER.send(new ProducerRecord<>(TOPIC, key.getBytes(UTF_8), value));
        PRODUCER.flush();
    }

    protected static Admin admin() {
        return Admin.create(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()));
    }

    /** Until the group has committed every record there is. */
    protected static void awaitConsumed() {
        try (var admin = admin()) {
            await().atMost(Duration.ofSeconds(40)).pollInterval(Duration.ofMillis(100)).until(() -> {
                var committed = admin.listConsumerGroupOffsets(GROUP).partitionsToOffsetAndMetadata().get();
                for (int i = 0; i < 3; i++) {
                    var partition = new TopicPartition(TOPIC, i);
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

    /** The group starts again from the first event the topic has, as after its offsets were lost. */
    protected void readAgainFromTheStart() {
        listeners.stop();
        try (var admin = admin()) {
            await().atMost(Duration.ofSeconds(20)).ignoreExceptions().until(() -> {
                admin.deleteConsumerGroups(List.of(GROUP)).all().get();        // refused while it has members
                return true;
            });
        } finally {
            listeners.start();
        }
    }

    protected ResponseEntity<JsonNode> call(HttpMethod method, String userId, String path) {
        var response = RestClient.create("http://127.0.0.1:" + port).method(method).uri(path).headers(h -> {
            h.set("X-Caller-Token", GATEWAY);
            if (userId != null) {
                h.set("X-User-Id", userId);
            }
        }).retrieve().onStatus(s -> true, (rq, rs) -> { }).toEntity(String.class);
        return ResponseEntity.status(response.getStatusCode())
                .body(response.getBody() == null ? null : json.readTree(response.getBody()));
    }

    protected JsonNode list(String userId) {
        return call(HttpMethod.GET, userId, "/api/notifications?limit=100").getBody();
    }

    protected static List<String> movements(JsonNode page) {
        var ids = new ArrayList<String>();
        page.path("items").forEach(item -> ids.add(item.path("movementId").asString()));
        return ids;
    }
}
