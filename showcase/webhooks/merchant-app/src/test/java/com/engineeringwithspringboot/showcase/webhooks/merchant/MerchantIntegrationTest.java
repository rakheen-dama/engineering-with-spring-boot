package com.engineeringwithspringboot.showcase.webhooks.merchant;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The demo merchant against a real Postgres, called over HTTP as the platform calls it. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.config.name=merchant-app", "MERCHANT_DB_PASSWORD=unused",
                "management.tracing.export.enabled=false", "management.server.port=0", "LOG_FORMAT="})
@Testcontainers
class MerchantIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine");

    private static final String SECRET = "whsec_MfKQ9r8GKYqrTwjUPD8ILPZIo2LaLaSw";
    private static final String OTHER = "whsec_AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA";

    @LocalServerPort
    int port;
    @Autowired
    JdbcClient jdbc;

    RestClient http;
    String hook;
    String account;

    @BeforeEach
    void setUp() {
        http = RestClient.builder().baseUrl("http://127.0.0.1:" + port)
                .defaultStatusHandler(s -> true, (req, res) -> { }).build();
        hook = "h" + UUID.randomUUID().toString().substring(0, 8);
        account = "acct_m" + UUID.randomUUID().toString().substring(0, 8);
        http.put().uri("/admin/hooks/{h}/secrets", hook).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("secrets", List.of(SECRET))).retrieve().toBodilessEntity();
    }

    @Test
    void echoesTheChallengeUnlessToldToRefuse() {
        var echoed = post("{\"type\":\"endpoint.verification\",\"challenge\":\"abc\"}", Map.of());
        assertThat(echoed.getStatusCode().value()).isEqualTo(200);
        assertThat(echoed.getBody()).contains("\"challenge\":\"abc\"");

        behave(List.of(), true);
        assertThat(post("{\"type\":\"endpoint.verification\",\"challenge\":\"abc\"}", Map.of()).getStatusCode().value())
                .isEqualTo(400);
    }

    @Test
    void appliesASignedWebhookOnceAndBooksThePaymentOnce() {
        var order = UUID.randomUUID();
        var paid = event("evt_paid", "order.paid", order, "PAID", 2, 2500);

        assertThat(send("evt_paid", paid, SECRET).getBody()).isEqualTo("applied");
        assertThat(send("evt_paid", paid, SECRET).getBody()).isEqualTo("duplicate");

        assertThat(revenue()).containsEntry("count", 1).containsEntry("totalCents", 2500);
    }

    @Test
    void anOlderStatusArrivingLateKeepsTheNewerOneButStillBooksThePayment() {
        var order = UUID.randomUUID();
        send("evt_s", event("evt_s", "order.shipped", order, "SHIPPED", 3, 900), SECRET);
        var late = send("evt_p", event("evt_p", "order.paid", order, "PAID", 2, 900), SECRET);

        assertThat(late.getBody()).isEqualTo("applied: payment booked, status older than stored (kept v3)");
        assertThat(jdbc.sql("SELECT status FROM orders_mirror WHERE order_id = :o").param("o", order)
                .query(String.class).single()).isEqualTo("SHIPPED");
        assertThat(revenue()).containsEntry("count", 1);
    }

    @Test
    void rejectsBadSignaturesAndOldTimestamps() {
        var body = event("evt_bad", "order.created", UUID.randomUUID(), "CREATED", 1, 100);
        assertThat(send("evt_bad", body, OTHER).getStatusCode().value()).isEqualTo(401);

        var old = Instant.now().minusSeconds(600).getEpochSecond();
        var response = post(body, headers("evt_old", old, body, SECRET));
        assertThat(response.getStatusCode().value()).isEqualTo(401);
        assertThat(response.getBody()).isEqualTo("timestamp outside tolerance");
    }

    @Test
    void failRulesAreUsedUpAndSentWithRetryAfter() {
        behave(List.of(new Rule("order.created", "fail", 503, 1, 5)), false);
        var body = event("evt_f", "order.created", UUID.randomUUID(), "CREATED", 1, 100);

        var failed = send("evt_f", body, SECRET);
        assertThat(failed.getStatusCode().value()).isEqualTo(503);
        assertThat(failed.getHeaders().getFirst("Retry-After")).isEqualTo("5");
        assertThat(send("evt_f", body, SECRET).getBody()).isEqualTo("applied");

        // Kept in the database: settings survive a restart, and the use is counted there.
        assertThat(jdbc.sql("SELECT rules ->> 0 FROM hooks WHERE name = :h").param("h", hook)
                .query(String.class).single()).contains("\"times\": 0");   // jsonb's formatting
        var log = http.get().uri("/admin/hooks/{h}/requests", hook).retrieve()
                .body(new ParameterizedTypeReference<List<Map<String, Object>>>() { });
        assertThat(log).hasSize(2);
    }

    /** Review of #63: an unsigned request used up a rule meant for the platform's next delivery. */
    @Test
    void aRequestThatIsNotASignedDeliveryDoesNotUseUpARule() {
        behave(List.of(new Rule("order.created", "fail", 503, 1, null)), false);
        var body = event("evt_u", "order.created", UUID.randomUUID(), "CREATED", 1, 100);

        assertThat(post(body, Map.of()).getStatusCode().value()).isEqualTo(401);
        assertThat(send("evt_u", body, SECRET).getStatusCode().value()).isEqualTo(503);
        assertThat(send("evt_u", body, SECRET).getBody()).isEqualTo("applied");
    }

    /** Review of #63: two hooks of one account that both got order.paid booked the payment twice. */
    @Test
    void aPaymentIsBookedOncePerAccountWhicheverHooksReceiveIt() {
        var second = "h" + UUID.randomUUID().toString().substring(0, 8);
        http.put().uri("/admin/hooks/{h}/secrets", second).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("secrets", List.of(SECRET))).retrieve().toBodilessEntity();
        var paid = event("evt_two", "order.paid", UUID.randomUUID(), "PAID", 2, 700);

        assertThat(send("evt_two", paid, SECRET).getBody()).isEqualTo("applied");
        var timestamp = Instant.now().getEpochSecond();
        var other = http.post().uri("/hooks/{h}", second).contentType(MediaType.APPLICATION_JSON)
                .headers(h -> headers("evt_two", timestamp, paid, SECRET).forEach(h::set)).body(paid.getBytes(UTF_8))
                .retrieve().toEntity(String.class);
        assertThat(other.getBody()).isEqualTo("applied: payment already booked (another hook)");

        assertThat(revenue()).containsEntry("count", 1).containsEntry("totalCents", 700);
    }

    /**
     * Review of #63: a secret with bad Base64 padding was accepted, and the verifier then failed on it before trying
     * the working one. It is refused; and a key that doesn't decode is skipped, not fatal.
     */
    @Test
    void aSecretThatDoesNotDecodeIsRefusedAndNeverBlocksTheGoodOne() {
        var refused = http.post().uri("/admin/hooks/{h}/secrets", hook).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("secret", "whsec_AAAAAAAAAAAAAAAAAAAAA=")).retrieve().toEntity(String.class);
        assertThat(refused.getStatusCode().value()).isEqualTo(400);

        jdbc.sql("UPDATE hooks SET secrets = jsonb_build_array('whsec_AAAAAAAAAAAAAAAAAAAAA=', :good) WHERE name = :h")
                .param("good", SECRET).param("h", hook).update();
        var body = event("evt_k", "order.created", UUID.randomUUID(), "CREATED", 1, 100);
        assertThat(send("evt_k", body, SECRET).getBody()).isEqualTo("applied");
    }

    private void behave(List<Rule> rules, boolean refuse) {
        var r = http.put().uri("/admin/hooks/{h}/behaviour", hook).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("rules", rules, "refuseChallenge", refuse)).retrieve().toBodilessEntity();
        assertThat(r.getStatusCode().is2xxSuccessful()).isTrue();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> revenue() {
        return http.get().uri("/admin/accounts/{a}/revenue", account).retrieve().body(Map.class);
    }

    private String event(String id, String type, UUID order, String status, int version, long amount) {
        return """
                {"id":"%s","type":"%s","timestamp":"%s","accountId":"%s",\
                "data":{"orderId":"%s","status":"%s","amountCents":%d,"version":%d}}"""
                .formatted(id, type, Instant.now(), account, order, status, amount, version);
    }

    private ResponseEntity<String> send(String id, String body, String secret) {
        return post(body, headers(id, Instant.now().getEpochSecond(), body, secret));
    }

    private ResponseEntity<String> post(String body, Map<String, String> headers) {
        return http.post().uri("/hooks/{h}", hook).contentType(MediaType.APPLICATION_JSON)
                .headers(h -> headers.forEach(h::set)).body(body.getBytes(UTF_8))
                .retrieve().toEntity(String.class);
    }

    private static Map<String, String> headers(String id, long timestamp, String body, String secret) {
        var signature = Base64.getEncoder().encodeToString(
                Verifier.hmac(secret, (id + "." + timestamp + "." + body).getBytes(UTF_8)));
        return Map.of("webhook-id", id, "webhook-timestamp", Long.toString(timestamp),
                "webhook-signature", "v1," + signature);
    }
}
