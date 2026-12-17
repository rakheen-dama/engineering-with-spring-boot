package com.engineeringwithspringboot.showcase.webhooks.subscriptions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

/** The control plane against real Postgres and Kafka, with a local server playing the merchant's URL. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.config.name=subscription-service", "SUBSCRIPTIONS_DB_PASSWORD=unused",
                "subscriptions.egress-allowed-hosts=127.0.0.1", "management.tracing.export.enabled=false",
                "management.server.port=0", "LOG_FORMAT="})
@Testcontainers
class EndpointsIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine");

    @Container
    @ServiceConnection
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.4.0");

    static HttpServer merchant;

    @LocalServerPort
    int port;
    @Autowired
    JsonMapper json;

    record Registration(Endpoint endpoint, String secret, String verification) {
    }

    record Rotation(Endpoint endpoint, String secret, Instant previousExpiresAt) {
    }

    @BeforeAll
    static void startMerchant() throws IOException {
        merchant = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        merchant.createContext("/echo", exchange -> {
            var body = new String(exchange.getRequestBody().readAllBytes());
            var challenge = body.replaceAll(".*\"challenge\":\"([^\"]+)\".*", "$1");
            var answer = ("{\"challenge\":\"" + challenge + "\"}").getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        merchant.createContext("/refuse", exchange -> {
            exchange.sendResponseHeaders(400, -1);
            exchange.close();
        });
        merchant.start();
    }

    @AfterAll
    static void stopMerchant() {
        merchant.stop(0);
    }

    @Test
    void anEndpointThatEchoesTheChallengeIsActiveAndPublished() {
        var reg = register("acct_sub_it", url("/echo")).body(Registration.class);
        assertThat(reg.endpoint().status()).isEqualTo("ACTIVE");
        assertThat(reg.secret()).startsWith("whsec_");

        var snapshot = json.readTree(awaitSnapshot(reg.endpoint().id(), 1));
        assertThat(snapshot.get("status").asString()).isEqualTo("ACTIVE");
        assertThat(snapshot.get("secrets").get(0).get("value").asString()).isEqualTo(reg.secret());
    }

    @Test
    void anEndpointThatDoesNotEchoStaysPending() {
        var reg = register("acct_sub_it", url("/refuse")).body(Registration.class);
        assertThat(reg.endpoint().status()).isEqualTo("PENDING_VERIFICATION");
        assertThat(reg.verification()).contains("challenge not echoed");
    }

    @Test
    void internalAddressesAreRefusedWithAReason() {
        var refused = register("acct_sub_it", "http://169.254.169.254/latest/meta-data").toEntity(String.class);
        assertThat(refused.getStatusCode().value()).isEqualTo(422);
        assertThat(refused.getBody()).contains("internal address");

        var notHttp = register("acct_sub_it", "file:///etc/passwd").toEntity(String.class);
        assertThat(notHttp.getStatusCode().value()).isEqualTo(422);

        var badType = client().post().uri("/accounts/{a}/endpoints", "acct_sub_it")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("url", url("/echo"), "eventTypes", List.of("order.refunded"))).retrieve()
                .toEntity(String.class);
        assertThat(badType.getStatusCode().value()).isEqualTo(400);
    }

    @Test
    void rotationKeepsThePreviousSecretSigningForTheOverlap() {
        var reg = register("acct_sub_it", url("/echo")).body(Registration.class);
        var rotation = client().post().uri("/accounts/{a}/endpoints/{id}/rotate-secret", "acct_sub_it",
                reg.endpoint().id()).retrieve().body(Rotation.class);

        assertThat(rotation.secret()).isNotEqualTo(reg.secret());
        assertThat(rotation.previousExpiresAt()).isBetween(Instant.now().plus(Duration.ofHours(23)),
                Instant.now().plus(Duration.ofHours(25)));
        assertThat(rotation.endpoint().previousSecretExpiresAt()).isNotNull();

        var snapshot = json.readTree(awaitSnapshot(reg.endpoint().id(), 2));
        assertThat(snapshot.get("secrets")).hasSize(2);
        assertThat(snapshot.get("secrets").get(0).get("value").asString()).isEqualTo(rotation.secret());
    }

    private String url(String path) {
        return "http://127.0.0.1:" + merchant.getAddress().getPort() + path;
    }

    private RestClient.ResponseSpec register(String account, String url) {
        return client().post().uri("/accounts/{a}/endpoints", account).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("url", url, "eventTypes", List.of("order.created", "order.paid"))).retrieve();
    }

    private RestClient client() {
        return RestClient.builder().baseUrl("http://127.0.0.1:" + port)
                .defaultStatusHandler(s -> true, (req, res) -> { }).build();
    }

    /** The newest snapshot of this endpoint on the compacted topic, once it has at least this version. */
    private static String awaitSnapshot(UUID endpoint, long version) {
        var props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "it-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        var latest = new String[1];
        try (var consumer = new KafkaConsumer<>(props, new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of("webhook.subscriptions"));
            await().atMost(Duration.ofSeconds(30)).until(() -> {
                consumer.poll(Duration.ofMillis(200)).forEach(r -> {
                    if (r.key().equals(endpoint.toString())) {
                        latest[0] = r.value();
                    }
                });
                return latest[0] != null && latest[0].contains("\"version\":" + version);
            });
        }
        return latest[0];
    }
}
