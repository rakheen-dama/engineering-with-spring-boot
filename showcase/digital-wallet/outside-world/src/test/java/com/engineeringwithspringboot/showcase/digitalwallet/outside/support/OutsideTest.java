package com.engineeringwithspringboot.showcase.digitalwallet.outside.support;

import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The stand-in as it runs, with its own database, next to a Pennywell made from the contracts. Times are shorter. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=outside-world", "management.server.port=0", "management.tracing.export.enabled=false",
        "LOG_FORMAT=", "OUTSIDE_DB_PASSWORD=" + Postgres.PASSWORD, "GATEWAY_TO_OUTSIDE_TOKEN=" + OutsideTest.GATEWAY,
        "FUNDING_TO_NETWORK_TOKEN=" + OutsideTest.FUNDING, "NETWORK_WEBHOOK_SECRET=" + OutsideTest.SECRET,
        "outside.network.settle-after=300ms", "outside.network.settle-every=50ms", "outside.network.quiet-hold=1s",
        "outside.network.quiet-holds=4", "outside.events.send-every=50ms", "outside.events.timeout=1s",
        "outside.events.attempts=4", "outside.events.backoff=100ms", "outside.events.max-backoff=300ms",
        "outside.crowd.customers=6", "outside.crowd.top-ups-at-once=3", "outside.crowd.rush-for=2s",
        "outside.crowd.back-and-forth-times=50", "outside.crowd.back-and-forth-at-once=8",
        "outside.crowd.retry-every=100ms", "outside.crowd.call-timeout=1s", "outside.crowd.look-timeout=300ms",
        "outside.crowd.give-up-after=6s"})
public abstract class OutsideTest {

    static final String GATEWAY = "test-token-gateway-to-outside";
    static final String FUNDING = "test-token-funding-to-network";
    protected static final String SECRET = "whsec_test";
    protected static final FakePennywell PENNYWELL = new FakePennywell();

    @DynamicPropertySource
    static void surroundings(DynamicPropertyRegistry registry) {
        registry.add("OUTSIDE_DB_URL", () -> Postgres.url("outside"));
        registry.add("PENNYWELL_URL", PENNYWELL::url);
        registry.add("PENNYWELL_WEBHOOK_URL", () -> PENNYWELL.url() + "/webhooks/payments");
    }

    @LocalServerPort
    int port;
    @Autowired
    protected JdbcClient db;
    @Autowired
    protected JsonMapper json;

    @BeforeEach
    void everythingWorks() {
        faults(Map.of("quiet", false, "loseNextEvent", false, "repeatNextEvent", false, "failNextPayout", false,
                "overchargeNextCard", false));
        // Nothing of an earlier test is still to be sent.
        await().atMost(Duration.ofSeconds(10)).until(() -> db.sql("""
                SELECT (SELECT count(*) FROM charges WHERE status = 'processing')
                     + (SELECT count(*) FROM payouts WHERE status = 'processing')
                     + (SELECT count(*) FROM events WHERE state = 'waiting')""").query(Long.class).single() == 0);
        db.sql("DELETE FROM events").update();
        PENNYWELL.reset();
    }

    protected JsonNode faults(Map<String, Boolean> change) {
        return demo(HttpMethod.PUT, "/api/demo/network/faults", change).getBody();
    }

    protected ResponseEntity<JsonNode> demo(HttpMethod method, String path, Object body) {
        return call(method, path, GATEWAY, null, body);
    }

    protected ResponseEntity<JsonNode> network(HttpMethod method, String path, String key, Object body) {
        return call(method, path, FUNDING, key, body);
    }

    protected ResponseEntity<JsonNode> charge(String key, long amount) {
        return network(HttpMethod.POST, "/v1/charges", key, payment("npm_test_card", amount, key));
    }

    protected ResponseEntity<JsonNode> payout(String key, long amount) {
        return network(HttpMethod.POST, "/v1/payouts", key, payment("npm_test_bank", amount, key));
    }

    protected static Map<String, Object> payment(String method, long amount, String reference) {
        return Map.of("amount", amount, "paymentMethod", method, "reference", reference);
    }

    /** What the network recorded for a reference: {@code charges}, {@code payouts}, {@code events}. */
    protected JsonNode records(String reference) {
        return demo(HttpMethod.GET, "/api/demo/network/records?reference=" + reference, null).getBody();
    }

    protected List<JsonNode> events(String reference) {
        return records(reference).path("events").valueStream().toList();
    }

    protected List<FakePennywell.Received> received(String reference) {
        return PENNYWELL.events.stream().filter(e -> e.reference().equals(reference)).toList();
    }

    private ResponseEntity<JsonNode> call(HttpMethod method, String path, String token, String key, Object body) {
        var request = RestClient.create("http://127.0.0.1:" + port).method(method).uri(path).header("X-Caller-Token", token);
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).body(body instanceof String s ? s : json.writeValueAsString(body));
        }
        var response = request.retrieve().onStatus(s -> true, (rq, rs) -> { }).toEntity(String.class);
        return ResponseEntity.status(response.getStatusCode()).headers(response.getHeaders())
                .body(response.getBody() == null ? null : json.readTree(response.getBody()));
    }
}
