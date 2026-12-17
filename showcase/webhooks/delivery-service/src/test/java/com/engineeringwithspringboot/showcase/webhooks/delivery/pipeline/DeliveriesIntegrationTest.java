package com.engineeringwithspringboot.showcase.webhooks.delivery.pipeline;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.webhooks.delivery.DeliveryProperties;
import com.engineeringwithspringboot.showcase.webhooks.delivery.breaker.Breaker;
import com.engineeringwithspringboot.showcase.webhooks.delivery.events.IncomingEvent;
import com.engineeringwithspringboot.showcase.webhooks.delivery.subscriptions.Endpoint;
import com.engineeringwithspringboot.showcase.webhooks.delivery.subscriptions.Replica;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.data.SpanData;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The data plane against a real Postgres, with the real workers making real HTTP attempts to a local server
 * standing in for merchants. The Kafka listeners are off: fan-out is called directly, as the listener would.
 */
@SpringBootTest(properties = {
        "spring.config.name=delivery-service",
        "DELIVERY_DB_PASSWORD=unused",                       // the container's credentials win (service connection)
        "spring.kafka.listener.auto-startup=false",
        "management.server.port=0",
        "management.tracing.export.otlp.enabled=false",     // spans go to the in-memory exporter only
        "management.opentelemetry.tracing.export.schedule-delay=50ms",
        "delivery.egress-allowed-hosts=127.0.0.1",          // the stand-in merchant is on this machine
        "delivery.max-attempts=4",
        "delivery.retry-base=50ms",
        "delivery.retry-cap=200ms",
        "delivery.breaker-threshold=100",                   // off, unless a test is about it
        "delivery.lease=3s",
        "delivery.timeout=2s",
        "delivery.poll-interval-ms=20",
        "LOG_FORMAT="})
@Testcontainers
class DeliveriesIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine");

    private static final String SECRET = "whsec_MfKQ9r8GKYqrTwjUPD8ILPZIo2LaLaSw";

    /** Per path: the statuses to answer, in order (the last one repeats); and every request received. */
    static final Map<String, List<Integer>> ANSWERS = new ConcurrentHashMap<>();
    static final Map<String, AtomicInteger> CALLS = new ConcurrentHashMap<>();
    static final List<Map<String, String>> SIGNED = new CopyOnWriteArrayList<>();
    /** Per path: a response body to send (none otherwise). */
    static final Map<String, byte[]> BODIES = new ConcurrentHashMap<>();
    static HttpServer merchant;

    @TestConfiguration
    static class Spans {
        @Bean
        InMemorySpanExporter spans() {
            return InMemorySpanExporter.create();
        }
    }

    @Autowired
    InMemorySpanExporter spans;
    @Autowired
    Deliveries deliveries;
    @Autowired
    Replica replica;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    DeliveryProperties properties;

    @BeforeAll
    static void startMerchant() throws IOException {
        merchant = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        merchant.createContext("/", exchange -> {
            var path = exchange.getRequestURI().getPath();
            int n = CALLS.computeIfAbsent(path, p -> new AtomicInteger()).getAndIncrement();
            var answers = ANSWERS.getOrDefault(path, List.of(200));
            int status = answers.get(Math.min(n, answers.size() - 1));
            var body = exchange.getRequestBody().readAllBytes();
            SIGNED.add(Map.of("path", path, "id", exchange.getRequestHeaders().getFirst("webhook-id"),
                    "timestamp", exchange.getRequestHeaders().getFirst("webhook-timestamp"),
                    "signature", exchange.getRequestHeaders().getFirst("webhook-signature"),
                    "body", new String(body, UTF_8)));
            var answer = BODIES.get(path);
            exchange.sendResponseHeaders(status, answer == null ? -1 : answer.length);
            if (answer != null) {
                exchange.getResponseBody().write(answer);
            }
            exchange.close();
        });
        merchant.start();
    }

    @AfterAll
    static void stopMerchant() {
        merchant.stop(0);
    }

    @Test
    void deliversASignedWebhookAndLogsTheAttempt() throws Exception {
        var endpoint = endpoint("/ok");
        var id = fanOut(endpoint);

        var d = awaitStatus(id, "DELIVERED");
        assertThat(d.delivery().attempts()).isEqualTo(1);
        assertThat(d.timeline()).singleElement().satisfies(t -> assertThat(t.result().statusCode()).isEqualTo(200));

        var request = SIGNED.stream().filter(r -> r.get("path").equals("/ok")).findFirst().orElseThrow();
        var expected = "v1," + java.util.Base64.getEncoder().encodeToString(hmac(
                (request.get("id") + "." + request.get("timestamp") + "." + request.get("body")).getBytes(UTF_8)));
        assertThat(request.get("signature")).isEqualTo(expected);
        assertThat(request.get("id")).isEqualTo(d.delivery().eventId());
    }

    @Test
    void retriesThenDiesThenAReplayDeliversItFromAttemptOne() {
        ANSWERS.put("/flaky", List.of(500, 500, 500, 500, 200));
        var id = fanOut(endpoint("/flaky"));

        var dead = awaitStatus(id, "DEAD");
        assertThat(dead.delivery().attempts()).isEqualTo(4);
        assertThat(dead.delivery().lastOutcome()).isEqualTo("HTTP 500");

        assertThat(deliveries.replay("acct_it", id)).isEqualTo(Deliveries.Replay.REPLAYED);
        var delivered = awaitStatus(id, "DELIVERED");
        assertThat(delivered.delivery().attempts()).isEqualTo(1);
        assertThat(delivered.timeline()).extracting(Timeline.Entry::run).containsExactly(1, 1, 1, 1, 2);
        assertThat(deliveries.replay("acct_it", id)).isEqualTo(Deliveries.Replay.NOT_FINISHED);
    }

    @Test
    void a410MarksTheEndpointGoneAndNothingMoreGoesToIt() {
        ANSWERS.put("/gone", List.of(410));
        var endpoint = endpoint("/gone");
        var id = fanOut(endpoint);

        awaitStatus(id, "DEAD");
        assertThat(deliveries.replay("acct_it", id)).isEqualTo(Deliveries.Replay.ENDPOINT_GONE);
        var next = event();
        assertThat(deliveries.fanOut(next, "{}", List.of(endpoint), null)).isZero();
        assertThat(CALLS.get("/gone").get()).isEqualTo(1);
    }

    @Test
    void aLateWorkerCannotChangeADeliveryClaimedSince() {
        var endpoint = endpoint("/late");
        var event = event();
        // A worker claimed the delivery (claim 1), sent it, and stalled; its lease has run out.
        jdbc.sql("INSERT INTO events (id, account_id, type, payload) VALUES (:e, 'acct_it', 'order.created', '{}')")
                .param("e", event.id()).update();
        var stale = jdbc.sql("""
                        INSERT INTO deliveries (event_id, endpoint_id, account_id, status, attempts, claim, lease_until)
                        VALUES (:e, :endpoint, 'acct_it', 'IN_FLIGHT', 1, 1, now() - interval '1 second')
                        RETURNING id, event_id, endpoint_id, account_id, attempts, claim, traceparent""")
                .param("e", event.id()).param("endpoint", endpoint.id())
                .query((rs, n) -> new Claimed(rs.getLong(1), rs.getString(2), rs.getObject(3, UUID.class),
                        rs.getString(4), rs.getInt(5), rs.getLong(6), rs.getString(7), false))
                .single();

        var id = stale.id();
        awaitStatus(id, "DELIVERED");                              // the lease ran out; a worker took it over
        deliveries.record(stale, new Outcome(Instant.now(), 5, 410, null, null, null));   // the stalled one wakes

        var d = deliveries.detail("acct_it", id).orElseThrow();
        assertThat(d.delivery().status()).isEqualTo("DELIVERED");    // its 410 is old news
        assertThat(jdbc.sql("SELECT count(*) FROM endpoint_health WHERE endpoint_id = :id AND gone")
                .param("id", endpoint.id()).query(Integer.class).single()).isZero();
    }

    /**
     * QA 2026-12-17 (k3d) O1: the warning that a lease ran out was logged outside any trace and named only the
     * delivery, so a duplicate delivery couldn't be traced back to it. It is logged in the attempt's trace (the one
     * the event started) and names the event and the endpoint; the attempt span says the lease had expired.
     */
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void aReclaimedDeliveryIsLoggedInItsTraceWithTheEventAndEndpoint(CapturedOutput output) {
        var endpoint = endpoint("/reclaimed");
        var event = event();
        var traceId = UUID.randomUUID().toString().replace("-", "");
        jdbc.sql("INSERT INTO events (id, account_id, type, payload) VALUES (:e, 'acct_it', 'order.created', '{}')")
                .param("e", event.id()).update();
        long id = jdbc.sql("""
                        INSERT INTO deliveries (event_id, endpoint_id, account_id, status, attempts, claim, lease_until,
                                                traceparent)
                        VALUES (:e, :endpoint, 'acct_it', 'IN_FLIGHT', 1, 1, now() - interval '1 second', :tp)
                        RETURNING id""")
                .param("e", event.id()).param("endpoint", endpoint.id())
                .param("tp", "00-" + traceId + "-00f067aa0ba902b7-01")
                .query(Long.class).single();

        awaitStatus(id, "DELIVERED");

        var span = await().atMost(Duration.ofSeconds(10)).until(() -> spans.getFinishedSpanItems().stream()
                .filter(s -> s.getName().equals("webhook attempt"))
                .filter(s -> Long.valueOf(id).equals(s.getAttributes().get(AttributeKey.longKey("webhook.delivery.id"))))
                .findFirst(), java.util.Optional::isPresent).orElseThrow();
        assertThat(span.getTraceId()).isEqualTo(traceId);
        assertThat(span.getAttributes().get(AttributeKey.booleanKey("webhook.lease_expired"))).isTrue();

        var warning = output.getOut().lines().filter(l -> l.contains("lease") && l.contains("delivery " + id + ":"))
                .findFirst().orElseThrow();
        assertThat(warning).contains(traceId).contains(event.id()).contains("order.created")
                .contains(endpoint.id().toString());
    }

    @Test
    void theLogPagesByKeyset() {
        var endpoint = endpoint("/paged");
        for (int i = 0; i < 5; i++) {
            fanOut(endpoint);
        }
        var filter = new DeliveryViews.Filter(endpoint.id(), null, null, null);
        var first = deliveries.page("acct_it", filter, null, 2);
        var second = deliveries.page("acct_it", filter, first.nextBefore(), 2);
        var third = deliveries.page("acct_it", filter, second.nextBefore(), 2);

        assertThat(first.items()).hasSize(2);
        assertThat(second.items()).hasSize(2);
        assertThat(third.items()).hasSize(1);
        assertThat(third.nextBefore()).isNull();
        assertThat(first.items().getLast().id()).isGreaterThan(second.items().getFirst().id());
    }

    /** QA 2026-12-17 O1: every attempt span looked the same, failed or not. */
    @Test
    void eachAttemptSpanSaysWhatHappenedAndAFailureIsAnError() {
        ANSWERS.put("/span", List.of(503, 200));
        var id = fanOut(endpoint("/span"));
        awaitStatus(id, "DELIVERED");

        List<SpanData> attempts = await().atMost(Duration.ofSeconds(10)).until(() -> spans.getFinishedSpanItems().stream()
                .filter(s -> s.getName().equals("webhook attempt"))
                .filter(s -> Long.valueOf(id).equals(s.getAttributes().get(AttributeKey.longKey("webhook.delivery.id"))))
                .toList(), list -> list.size() == 2);

        var failed = attempts.get(0);
        assertThat(failed.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
        assertThat(failed.getAttributes().get(AttributeKey.longKey("http.response.status_code"))).isEqualTo(503L);
        assertThat(failed.getAttributes().get(AttributeKey.stringKey("webhook.outcome"))).isEqualTo("failed");
        assertThat(failed.getAttributes().get(AttributeKey.longKey("webhook.attempt"))).isEqualTo(1L);
        assertThat(failed.getAttributes().get(AttributeKey.stringKey("webhook.event.type"))).isEqualTo("order.created");
        assertThat(failed.getAttributes().get(AttributeKey.stringKey("server.address"))).isEqualTo("127.0.0.1");

        var delivered = attempts.get(1);
        assertThat(delivered.getStatus().getStatusCode()).isNotEqualTo(StatusCode.ERROR);
        assertThat(delivered.getAttributes().get(AttributeKey.longKey("http.response.status_code"))).isEqualTo(200L);
        assertThat(delivered.getAttributes().get(AttributeKey.stringKey("webhook.outcome"))).isEqualTo("delivered");
        assertThat(delivered.getAttributes().asMap().values()).noneMatch(v -> String.valueOf(v).contains("whsec_"));
    }

    /**
     * Review of #63: an answer with a NUL byte couldn't be stored (Postgres refuses NUL in text), so the attempt's
     * transaction rolled back and the delivery, though delivered, was sent again at every lease.
     */
    @Test
    void anAnswerWithANulByteIsRecordedAndTheDeliveryIsDone() {
        BODIES.put("/nul", "ok\0done".getBytes(UTF_8));
        var id = fanOut(endpoint("/nul"));

        var d = awaitStatus(id, "DELIVERED");
        assertThat(d.timeline()).singleElement()
                .satisfies(t -> assertThat(t.result().responseBody()).isEqualTo("okdone"));
        assertThat(CALLS.get("/nul").get()).isEqualTo(1);
    }

    /**
     * Review of #63: a delivery whose last allowed attempt never recorded a result (its worker stopped) was claimed
     * again at every lease, past max-attempts, and sent again each time. It is dead instead, and says why.
     */
    @Test
    void aLastAttemptThatRecordedNothingMakesTheDeliveryDeadNotAFifthAttempt() {
        var endpoint = endpoint("/abandoned");
        var event = event();
        jdbc.sql("INSERT INTO events (id, account_id, type, payload) VALUES (:e, 'acct_it', 'order.created', '{}')")
                .param("e", event.id()).update();
        long id = jdbc.sql("""
                        INSERT INTO deliveries (event_id, endpoint_id, account_id, status, attempts, claim, lease_until)
                        VALUES (:e, :endpoint, 'acct_it', 'IN_FLIGHT', 4, 4, now() - interval '1 second')
                        RETURNING id""")
                .param("e", event.id()).param("endpoint", endpoint.id()).query(Long.class).single();

        var dead = awaitStatus(id, "DEAD");
        assertThat(dead.delivery().attempts()).isEqualTo(4);
        assertThat(dead.delivery().lastOutcome()).isEqualTo(Deliveries.ABANDONED);
        assertThat(CALLS.getOrDefault("/abandoned", new AtomicInteger()).get()).isZero();
        assertThat(deliveries.replay("acct_it", id)).isEqualTo(Deliveries.Replay.REPLAYED);
        assertThat(awaitStatus(id, "DELIVERED").delivery().attempts()).isEqualTo(1);
    }

    /** Review of #63: with a threshold of 1, the first failure of a new endpoint threw (its open_until was null). */
    @Test
    void withAThresholdOfOneTheFirstFailureOpensTheCircuit() {
        var p = properties;
        var breaker = new Breaker(jdbc, new DeliveryProperties(p.egressAllowedHosts(), p.timeout(), p.maxAttempts(),
                p.retryBase(), p.retryCap(), p.concurrencyPerEndpoint(), p.workers(), p.lease(), p.pollIntervalMs(),
                1, p.breakerCooldown(), p.responseBodyLimit(), p.retention(), p.shutdownGrace(), p.topics(),
                p.groups()));
        var endpointId = UUID.randomUUID();

        breaker.failed(endpointId);

        assertThat(jdbc.sql("SELECT open_until > now() FROM endpoint_health WHERE endpoint_id = :id")
                .param("id", endpointId).query(Boolean.class).single()).isTrue();
    }

    private Endpoint endpoint(String path) {
        var e = new Endpoint(UUID.randomUUID(), "acct_it", "http://127.0.0.1:" + merchant.getAddress().getPort() + path,
                List.of("order.created"), "ACTIVE", 1, List.of(new Endpoint.Secret(SECRET, null)));
        replica.apply(e);
        return e;
    }

    private static IncomingEvent event() {
        return new IncomingEvent("evt_" + UUID.randomUUID(), "order.created", "acct_it", UUID.randomUUID().toString(),
                Instant.now());
    }

    private long fanOut(Endpoint endpoint) {
        var event = event();
        var payload = "{\"id\":\"" + event.id() + "\",\"type\":\"order.created\"}";
        assertThat(deliveries.fanOut(event, payload, List.of(endpoint), null)).isEqualTo(1);
        return jdbc.sql("SELECT id FROM deliveries WHERE event_id = :e").param("e", event.id())
                .query(Long.class).single();
    }

    private DeliveryViews.Detail awaitStatus(long id, String status) {
        await().atMost(Duration.ofSeconds(20)).until(
                () -> deliveries.detail("acct_it", id).map(d -> d.delivery().status().equals(status)).orElse(false));
        return deliveries.detail("acct_it", id).orElseThrow();
    }

    private static byte[] hmac(byte[] content) throws Exception {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(java.util.Base64.getDecoder().decode(SECRET.substring(6)), "HmacSHA256"));
        return mac.doFinal(content);
    }
}
