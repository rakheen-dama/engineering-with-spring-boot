package com.engineeringwithspringboot.showcase.paymentsystem.webhooks;

import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.deliveries.Workers;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The whole service against a real Postgres (with compose's roles) and a real Kafka, sending to shops on this machine.
 * One context for every test class, so each test makes its own merchant. Names resolve as the test says ({@link Dns}).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=webhook-service", "management.server.port=0", "LOG_FORMAT=",
        "management.tracing.export.otlp.enabled=false", "management.tracing.sampling.probability=1.0",
        "management.opentelemetry.tracing.export.schedule-delay=50ms",
        "WEBHOOKS_DB_PASSWORD=" + ServiceTest.PASSWORD,
        "GATEWAY_TO_WEBHOOKS_TOKEN=" + ServiceTest.TOKEN, "WEBHOOKS_SECRETS_KEY=0123456789abcdef0123456789abcdef",
        "webhooks.timeout=1s", "webhooks.connect-timeout=500ms", "webhooks.lease=2s", "webhooks.poll-interval=50ms",
        "webhooks.max-attempts=3", "webhooks.retry-base=100ms", "webhooks.retry-cap=400ms"})
@Import(ServiceTest.Beans.class)
public abstract class ServiceTest {

    static final String PASSWORD = "test-password";
    static final String TOKEN = "test-token-gateway-to-webhooks";
    protected static final String SHOP_HOST = "shop.test";
    protected static final String TOPIC = "payments.public.payment_intents";

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine")
            .withDatabaseName("postgres").withUsername("postgres").withPassword("postgres")
            .withEnv(Map.of("PAYMENTS_DB_PASSWORD", PASSWORD, "VAULT_DB_PASSWORD", PASSWORD,
                    "RECONCILIATION_DB_PASSWORD", PASSWORD, "WEBHOOKS_DB_PASSWORD", PASSWORD,
                    "CARDNETWORK_DB_PASSWORD", PASSWORD, "SHOP_DB_PASSWORD", PASSWORD, "PAYMENTS_CDC_PASSWORD", PASSWORD))
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../postgres/init.sh"), 0755),
                    "/docker-entrypoint-initdb.d/init.sh");
    protected static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.4.0");
    protected static final FakeShop SHOP = new FakeShop();

    static {
        Startables.deepStart(POSTGRES, KAFKA).join();
        try (var admin = admin()) {
            admin.createTopics(List.of(new NewTopic(TOPIC, 3, (short) 1))).all().toCompletionStage()
                    .toCompletableFuture().join();
        }
    }

    protected static Admin admin() {
        return Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()));
    }

    @DynamicPropertySource
    static void infra(DynamicPropertyRegistry registry) {
        registry.add("webhooks.allowed-hosts", () -> SHOP_HOST + ":" + SHOP.port());
        registry.add("WEBHOOKS_DB_URL", () -> "jdbc:postgresql://" + POSTGRES.getHost() + ":"
                + POSTGRES.getMappedPort(5432) + "/webhooks");
        registry.add("KAFKA_BOOTSTRAP_SERVERS", KAFKA::getBootstrapServers);
    }

    /** What names resolve to: the allow-listed shop is on this machine, anything else is unknown until a test says. */
    public static final class Dns implements DnsResolver {

        public final Map<String, String> names = new ConcurrentHashMap<>(Map.of(SHOP_HOST, "127.0.0.1"));

        @Override
        public InetAddress[] resolve(String host) throws UnknownHostException {
            var address = names.get(host);
            try {
                return new InetAddress[] {InetAddress.ofLiteral(address == null ? host : address)};
            } catch (IllegalArgumentException e) {
                throw new UnknownHostException(host);
            }
        }

        @Override
        public String resolveCanonicalHostname(String host) {
            return host;
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Beans {

        @Bean
        @Primary
        Dns testDns() {
            return new Dns();
        }

        @Bean
        InMemorySpanExporter spans() {
            return InMemorySpanExporter.create();
        }
    }

    @LocalServerPort
    int port;
    @Autowired
    protected JdbcClient jdbc;
    @Autowired
    protected Dns dns;
    @Autowired
    protected Workers workers;
    @Autowired
    protected InMemorySpanExporter spans;
    @Autowired
    protected JsonMapper json;

    protected static String newMerchant() {
        return "m_" + random24();
    }

    protected static String newPayment() {
        return "pi_" + random24();
    }

    private static String random24() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 24);
    }

    protected static String shopUrl(String path) {
        return "http://" + SHOP_HOST + ":" + SHOP.port() + path;
    }

    /** Calls the service as the gateway does, for this merchant. */
    protected ResponseEntity<JsonNode> call(HttpMethod method, String merchant, String path, Object body) {
        var request = RestClient.create("http://127.0.0.1:" + port).method(method).uri(java.net.URI.create(
                "http://127.0.0.1:" + port + path)).header("X-Caller-Token", TOKEN);
        if (merchant != null) {
            request.header("X-Merchant-Id", merchant);
        }
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).body(json.writeValueAsString(body));
        }
        var response = request.retrieve().onStatus(s -> true, (rq, rs) -> { }).toEntity(String.class);
        return ResponseEntity.status(response.getStatusCode())
                .body(response.getBody() == null ? null : json.readTree(response.getBody()));
    }

    protected JsonNode get(String merchant, String path) {
        return call(HttpMethod.GET, merchant, path, null).getBody();
    }

    /** Registers the endpoint and returns the answer, secret included. */
    protected JsonNode register(String merchant, String url) {
        var response = call(HttpMethod.POST, merchant, "/v1/webhook-endpoints", Map.of("url", url));
        if (response.getStatusCode().value() != 201) {
            throw new AssertionError("not registered: " + response);
        }
        return response.getBody();
    }

    /** One event with a delivery for this endpoint, as the fan-out stores it. Returns the delivery's id. */
    protected long deliveryFor(String merchant, String endpointId, String traceparent) {
        var event = "evt_" + random24();
        jdbc.sql("""
                INSERT INTO events (id, merchant_id, payment_intent, type, payload, traceparent)
                VALUES (:id, :merchant, :payment, 'payment_intent.succeeded', :payload, :tp)""")
                .param("id", event).param("merchant", merchant).param("payment", newPayment())
                .param("payload", "{\"id\":\"" + event + "\"}").param("tp", traceparent).update();
        return jdbc.sql("INSERT INTO deliveries (event_id, endpoint_id, merchant_id) VALUES (:event, :endpoint, :merchant) RETURNING id")
                .param("event", event).param("endpoint", endpointId).param("merchant", merchant).query(Long.class).single();
    }

    protected String status(long delivery) {
        return jdbc.sql("SELECT status FROM deliveries WHERE id = :id").param("id", delivery).query(String.class).single();
    }

    protected void awaitStatus(long delivery, String status) {
        await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(50)).until(() -> status(delivery).equals(status));
    }
}
