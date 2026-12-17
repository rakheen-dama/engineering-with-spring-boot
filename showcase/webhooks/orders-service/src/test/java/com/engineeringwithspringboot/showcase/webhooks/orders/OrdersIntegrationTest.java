package com.engineeringwithspringboot.showcase.webhooks.orders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

/** The store against real Postgres and Kafka: each change and its event commit together; the relay sends it. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.config.name=orders-service", "ORDERS_DB_PASSWORD=unused",
                "management.tracing.export.enabled=false", "management.server.port=0", "LOG_FORMAT="})
@Testcontainers
class OrdersIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine");

    @Container
    @ServiceConnection
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.4.0");

    @LocalServerPort
    int port;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    JsonMapper json;

    @Test
    void everyChangeEmitsAVersionedEventKeyedByOrder() {
        var http = client();
        var account = "acct_orders_it";
        var created = http.post().uri("/accounts/{a}/orders", account).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("amountCents", 4200)).retrieve().body(Order.class);
        http.post().uri("/accounts/{a}/orders/{id}/pay", account, created.id()).retrieve().toBodilessEntity();
        var shipped = http.post().uri("/accounts/{a}/orders/{id}/ship", account, created.id()).retrieve()
                .body(Order.class);
        assertThat(shipped.version()).isEqualTo(3);

        var records = read(created.id().toString(), 3);
        assertThat(records).extracting(ConsumerRecord::key).containsOnly(created.id().toString());
        assertThat(records).extracting(r -> json.readTree(r.value()).get("type").asString())
                .containsExactly("order.created", "order.paid", "order.shipped");
        assertThat(records).extracting(r -> json.readTree(r.value()).at("/data/version").asInt())
                .containsExactly(1, 2, 3);
        assertThat(jdbc.sql("SELECT count(*) FROM outbox WHERE sent_at IS NULL").query(Integer.class).single())
                .isZero();
    }

    @Test
    void refusesBadInputAndImpossibleTransitionsWithProblemDetails() {
        var http = client();
        var bad = http.post().uri("/accounts/{a}/orders", "acct_orders_it").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("amountCents", -5)).retrieve().toEntity(String.class);
        assertThat(bad.getStatusCode().value()).isEqualTo(400);
        assertThat(bad.getHeaders().getContentType().toString()).isEqualTo("application/problem+json");

        var badAccount = http.get().uri("/accounts/{a}/orders", "Robert'); DROP TABLE").retrieve()
                .toEntity(String.class);
        assertThat(badAccount.getStatusCode().value()).isEqualTo(400);

        var order = http.post().uri("/accounts/{a}/orders", "acct_orders_it").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("amountCents", 1)).retrieve().body(Order.class);
        var ship = http.post().uri("/accounts/{a}/orders/{id}/ship", "acct_orders_it", order.id()).retrieve()
                .toEntity(String.class);
        assertThat(ship.getStatusCode().value()).isEqualTo(409);
        assertThat(ship.getBody()).contains("the order is not PAID");

        var missing = http.post().uri("/accounts/{a}/orders/{id}/pay", "acct_orders_it", UUID.randomUUID()).retrieve()
                .toEntity(String.class);
        assertThat(missing.getStatusCode().value()).isEqualTo(404);
    }

    /** QA 2026-12-17 E1: {"amountCents": 1.5} was answered 201 with 1. Money is never truncated or coerced. */
    @Test
    void anAmountThatIsNotAWholeNumberIsRefusedNamingTheField() {
        var http = client();
        var account = "acct_orders_amounts";
        for (var body : new String[] {"{\"amountCents\":1.5}", "{\"amountCents\":\"12\"}", "{\"amountCents\":1e2}"}) {
            var response = http.post().uri("/accounts/{a}/orders", account)
                    .contentType(MediaType.APPLICATION_JSON).body(body).retrieve().toEntity(String.class);
            assertThat(response.getStatusCode().value()).as(body).isEqualTo(400);
            var problem = json.readTree(response.getBody());
            assertThat(problem.at("/errors/0/field").asString()).as(body).isEqualTo("amountCents");
            assertThat(problem.at("/errors/0/message").asString()).as(body).isEqualTo("must be a whole number");
        }
        assertThat(jdbc.sql("SELECT count(*) FROM orders WHERE account_id = :a").param("a", account)
                .query(Integer.class).single()).isZero();
    }

    /** QA 2026-12-17 E4: a validation failure said only "Validation failure". */
    @Test
    void validationErrorsNameEachField() {
        var response = client().post().uri("/accounts/{a}/orders", "acct_orders_it")
                .contentType(MediaType.APPLICATION_JSON).body(Map.of("amountCents", -5)).retrieve()
                .toEntity(String.class);
        var problem = json.readTree(response.getBody());
        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(problem.at("/errors/0/field").asString()).isEqualTo("amountCents");
        assertThat(problem.at("/detail").asString()).startsWith("amountCents: ");

        var badAccount = client().get().uri("/accounts/{a}/orders", "ACCT").retrieve().toEntity(String.class);
        assertThat(json.readTree(badAccount.getBody()).at("/errors/0/field").asString()).isEqualTo("accountId");
    }

    /** QA 2026-12-17 E6: request bodies were unbounded. */
    @Test
    void aBodyOverTheLimitIsRefusedWith413() {
        var response = client().post().uri("/accounts/{a}/orders", "acct_orders_it")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"amountCents\":1,\"pad\":\"" + "x".repeat(70 * 1024) + "\"}").retrieve()
                .toEntity(String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(413);
        assertThat(response.getHeaders().getContentType().toString()).startsWith("application/problem+json");
    }

    /**
     * Security review of #63: the actuator was on the port the gateway forwards to, so a path the gateway let through
     * unnormalized could reach it. It has its own port now (as the gateway's has).
     */
    @Test
    void theActuatorIsNotOnTheApiPort() {
        assertThat(client().get().uri("/actuator/prometheus").retrieve().toEntity(String.class)
                .getStatusCode().value()).isEqualTo(404);
        assertThat(client().get().uri("/actuator/health").retrieve().toEntity(String.class)
                .getStatusCode().value()).isEqualTo(404);
    }

    private RestClient client() {
        return RestClient.builder().baseUrl("http://127.0.0.1:" + port)
                .defaultStatusHandler(s -> true, (req, res) -> { }).build();
    }

    private static List<ConsumerRecord<String, String>> read(String key, int count) {
        var props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "it-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        try (var consumer = new KafkaConsumer<>(props, new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of("orders.events"));
            var found = new ArrayList<ConsumerRecord<String, String>>();
            await().atMost(Duration.ofSeconds(30)).until(() -> {
                consumer.poll(Duration.ofMillis(200)).forEach(r -> {
                    if (r.key().equals(key)) {
                        found.add(r);
                    }
                });
                return found.size() >= count;
            });
            return found;
        }
    }
}
