package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.Changes.Charge;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.JsonNode;

/**
 * The whole service with a real Postgres (compose's users and rights) and a real Kafka, next to stubs of the card
 * network and payment-service. Every test class shares the one context, so each test uses its own ids and its own days.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=reconciliation-service", "management.server.port=0",
        "management.tracing.export.otlp.enabled=false",
        "LOG_FORMAT=", "RECONCILIATION_DB_PASSWORD=" + IntegrationTest.PASSWORD,
        "GATEWAY_TO_RECONCILIATION_TOKEN=" + IntegrationTest.GATEWAY_TOKEN,
        "RECONCILIATION_TO_NETWORK_TOKEN=test-token-reconciliation_to_network",
        "RECONCILIATION_TO_PAYMENTS_TOKEN=test-token-reconciliation_to_payments",
        "SETTLEMENT_MARGIN=30s", "SETTLEMENT_SCHEDULED=false",
        "reconciliation.inquiry.poll-interval=100ms"})
public abstract class IntegrationTest {

    static final String PASSWORD = "test-password";
    static final String GATEWAY_TOKEN = "test-token-gateway_to_reconciliation";
    protected static final String INTENTS = "payments.public.payment_intents";
    protected static final String TRANSACTIONS = "payments.public.transactions";

    protected static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine")
            .withDatabaseName("postgres").withUsername("postgres").withPassword("postgres")
            .withEnv(Map.of("PAYMENTS_DB_PASSWORD", PASSWORD, "VAULT_DB_PASSWORD", PASSWORD,
                    "RECONCILIATION_DB_PASSWORD", PASSWORD, "WEBHOOKS_DB_PASSWORD", PASSWORD,
                    "CARDNETWORK_DB_PASSWORD", PASSWORD, "SHOP_DB_PASSWORD", PASSWORD, "PAYMENTS_CDC_PASSWORD", PASSWORD))
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../postgres/init.sh"), 0755),
                    "/docker-entrypoint-initdb.d/init.sh");
    protected static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.4.0")
            .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false");
    protected static final Outside OUTSIDE = new Outside();

    static {
        Startables.deepStart(POSTGRES, KAFKA).join();
        try (var admin = admin()) {
            admin.createTopics(List.of(new NewTopic(INTENTS, 3, (short) 1), new NewTopic(TRANSACTIONS, 3, (short) 1)))
                    .all().get();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    protected static Admin admin() {
        return Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()));
    }

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        registry.add("RECONCILIATION_DB_URL", () -> "jdbc:postgresql://" + POSTGRES.getHost() + ":"
                + POSTGRES.getMappedPort(5432) + "/reconciliation");
        registry.add("KAFKA_BOOTSTRAP_SERVERS", KAFKA::getBootstrapServers);
        registry.add("CARD_NETWORK_URL", OUTSIDE::networkUrl);
        registry.add("PAYMENTS_URL", OUTSIDE::paymentsUrl);
    }

    @Autowired
    protected JdbcClient jdbc;
    @Autowired
    protected KafkaTemplate<String, String> kafka;
    @LocalServerPort
    int port;

    // ── the change stream ──

    protected static String id(String prefix) {
        return prefix + ThreadLocalRandom.current().ints(24, 0, 62)
                .mapToObj(i -> "" + "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz".charAt(i))
                .collect(Collectors.joining());
    }

    /** A new charge of a new payment, of a merchant of its own. */
    protected static Charge charge(long amount, Instant createdAt) {
        return new Charge(id("tx_"), id("pi_"), id("m_"), amount, "usd", createdAt);
    }

    protected void publish(String topic, String key, String value) {
        var id = topic.equals(INTENTS) ? "id" : "payment_intent_id";
        kafka.send(topic, "{\"" + id + "\":\"" + key + "\"}", value).join();
    }

    protected long publishTransaction(Charge charge, String status, String op, Instant committedAt) {
        long lsn = Changes.nextLsn();
        publish(TRANSACTIONS, charge.paymentIntent(), Changes.transaction(charge, status, op, lsn, committedAt).toString());
        return lsn;
    }

    /** The charge in this status in our copy, as after its stream was read, and the same at payment-service. */
    protected Charge known(Charge charge, String status) {
        atPaymentService(charge, status);
        long lsn = publishTransaction(charge, status, "c", charge.createdAt());
        awaitRecorded(charge.reference(), lsn);
        return charge;
    }

    protected static void atPaymentService(Charge charge, String status) {
        OUTSIDE.charges.put(charge.reference(), new Outside.Charge(charge.reference(), charge.paymentIntent(),
                charge.merchantId(), charge.amount(), charge.currency(), status, null));
    }

    protected void awaitRecorded(String entityId, long lsn) {
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(20)).untilAsserted(() ->
                assertThat(count("SELECT count(*) FROM history WHERE entity_id = ? AND lsn = ?", entityId, lsn)).isOne());
    }

    protected long count(String sql, Object... params) {
        return jdbc.sql(sql).params(params).query(Long.class).single();
    }

    protected String text(String sql, Object... params) {
        return jdbc.sql(sql).params(params).query((rs, n) -> String.valueOf(rs.getString(1))).single();
    }

    // ── the API, as the gateway calls it ──

    protected record Answer(int status, JsonNode body) {
        public String code() {
            return body.path("code").asString();
        }
    }

    protected Answer asMerchant(String merchantId, String path) {
        return call(HttpMethod.GET, path, "X-Merchant-Id", merchantId, null);
    }

    protected Answer asOperator(String path) {
        return call(HttpMethod.GET, path, "X-User", "operator", null);
    }

    protected Answer asOperator(String path, String body) {
        return call(HttpMethod.POST, path, "X-User", "operator", body);
    }

    private Answer call(HttpMethod method, String path, String header, String value, String body) {
        var request = RestClient.create().method(method).uri(java.net.URI.create("http://127.0.0.1:" + port + path))
                .header("X-Caller-Token", GATEWAY_TOKEN).header(header, value);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).body(body);
        }
        return request.exchange((sent, response) -> new Answer(response.getStatusCode().value(),
                Changes.JSON.readTree(response.getBody().readAllBytes())));
    }

    protected static List<JsonNode> items(Answer answer) {
        assertThat(answer.status()).as(answer.body().toString()).isEqualTo(200);
        return answer.body().required("items").valueStream().toList();
    }
}
