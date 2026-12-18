package com.engineeringwithspringboot.showcase.paymentsystem.network;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The stand-in does what the contracts say, every time the same. A lost answer is held 2 s here, not 30. */
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=card-network", "management.server.port=0", "management.tracing.export.enabled=false",
        "LOG_FORMAT=", "CARDNETWORK_DB_PASSWORD=" + NetworkTest.PASSWORD, "NETWORK_LOST_ANSWER_HOLD=2s",
        "GATEWAY_TO_NETWORK_TOKEN=" + NetworkTest.GATEWAY, "RECONCILIATION_TO_NETWORK_TOKEN=" + NetworkTest.RECONCILIATION,
        "VAULT_TO_NETWORK_TOKEN=" + NetworkTest.VAULT})
class NetworkTest {

    static final String PASSWORD = "test-password";
    static final String GATEWAY = "test-token-gateway-to-network";
    static final String RECONCILIATION = "test-token-reconciliation-to-network";
    static final String VAULT = "test-token-vault-to-network";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String APPROVING = "4242424242424242";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine")
            .withDatabaseName("postgres").withUsername("postgres").withPassword("postgres")
            .withEnv(Map.of("PAYMENTS_DB_PASSWORD", PASSWORD, "VAULT_DB_PASSWORD", PASSWORD,
                    "RECONCILIATION_DB_PASSWORD", PASSWORD, "WEBHOOKS_DB_PASSWORD", PASSWORD,
                    "CARDNETWORK_DB_PASSWORD", PASSWORD, "SHOP_DB_PASSWORD", PASSWORD, "PAYMENTS_CDC_PASSWORD", PASSWORD))
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../postgres/init.sh"), 0755),
                    "/docker-entrypoint-initdb.d/init.sh");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("CARDNETWORK_DB_URL", () -> "jdbc:postgresql://" + POSTGRES.getHost() + ":"
                + POSTGRES.getMappedPort(5432) + "/cardnetwork");
    }

    @LocalServerPort
    int port;

    @Autowired
    JdbcClient jdbc;

    record Answer(int status, JsonNode body) {

        String text(String field) {
            return body.required(field).asString();
        }
    }

    @BeforeEach
    void noFaults() {
        call(HttpMethod.DELETE, "/demo/faults", GATEWAY, null);
    }

    // ── Authorizations ──────────────────────────────────────────────────

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {"4242424242424242, approved, -", "4000000000000002, declined, card_declined",
            "4000000000009995, declined, insufficient_funds", "4242424242424241, declined, invalid_number"})
    void theNumberDecides(String pan, String status, String declineCode) {
        var reference = reference();

        var answer = authorize(reference, "pi_1", pan);

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.body().propertyNames()).containsExactlyInAnyOrder("reference", "order", "merchant", "last4",
                "amount", "currency", "status", "authCode", "declineCode", "at");
        assertThat(answer.text("status")).isEqualTo(status);
        assertThat(answer.text("last4")).isEqualTo(pan.substring(12));
        assertThat(answer.body().get("declineCode").asStringOpt().orElse(null)).isEqualTo(declineCode);
        assertThat(answer.body().get("authCode").isString()).isEqualTo(status.equals("approved"));
        assertThat(inquire(reference)).isEqualTo(answer);
    }

    @Test
    void aReferenceIsDecidedOnceHoweverOftenAndHoweverFastItComes() throws Exception {
        var reference = reference();
        var order = order();
        var answers = atOnce(12, i -> authorize(reference, order, i % 2 == 0 ? APPROVING : "4000000000000002"));

        assertThat(new HashSet<>(answers)).hasSize(1);
        assertThat(count("reference", reference)).isEqualTo(1);
    }

    @Test
    void onlyTheLastFourDigitsAreKeptAndNoneAreLogged(CapturedOutput output) {
        var pan = "4916338506082832";
        var reference = reference();
        authorize(reference, order(), pan);
        post("/authorizations", VAULT, "{\"pan\":\"" + pan + "x\"}");
        post("/authorizations", VAULT, "{\"pan\":" + pan + "}");

        var rows = String.join("\n", jdbc.sql("SELECT a::text FROM authorizations a").query(String.class).list());
        assertThat(rows).contains(reference, "2832").doesNotContain(pan);
        assertThat(output.getAll()).doesNotContain(pan);
    }

    // ── Faults ──────────────────────────────────────────────────────────

    @Test
    void aLostAnswerIsRecordedAtOnceAndHeld() throws Exception {
        fault("{\"kind\":\"lose_answer\"}");
        var reference = reference();
        var order = order();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var held = executor.submit(() -> authorize(reference, order, APPROVING));

            Awaitility.await().atMost(Duration.ofMillis(1500)).until(() -> count("reference", reference) == 1);
            assertThat(held.isDone()).isFalse();
            assertThat(faults()).isEqualTo(JSON.readTree("{\"waiting\":[],\"holding\":1}"));
            var seen = call(HttpMethod.GET, "/demo/authorizations?order=" + order, GATEWAY, null).body();
            assertThat(seen.get("approvals").asInt()).isEqualTo(1);
            assertThat(inquire(reference).text("status")).isEqualTo("approved");
            assertThat(held.get().text("status")).as("long after everyone stopped waiting").isEqualTo("approved");
        }
        assertThat(faults().get("holding").asInt()).isZero();
    }

    @Test
    void aLostRequestLeavesNothingBehind() {
        fault("{\"kind\":\"lose_request\"}");
        var reference = reference();

        assertThatThrownBy(() -> impatient().post().uri("/authorizations").header("X-Caller-Token", VAULT)
                .contentType(MediaType.APPLICATION_JSON).body(authorization(reference, order(), APPROVING))
                .retrieve().body(String.class)).isInstanceOf(RestClientException.class);

        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> faults().get("holding").asInt() == 0);
        assertThat(count("reference", reference)).isZero();
        assertThat(inquire(reference).status()).isEqualTo(404);
    }

    @Test
    void faultsAreUsedUpInOrderOneAuthorizationEach() {
        fault("{\"kind\":\"slow_answer\",\"delayMs\":300,\"count\":2}");
        fault("{\"kind\":\"lose_request\"}");
        assertThat(faults().get("waiting")).hasSize(3);
        assertThat(faults().get("waiting").get(0)).isEqualTo(JSON.readTree("{\"kind\":\"slow_answer\",\"delayMs\":300}"));
        assertThat(faults().get("waiting").get(2)).isEqualTo(JSON.readTree("{\"kind\":\"lose_request\",\"delayMs\":null}"));

        assertThat(millis(() -> authorize(reference(), order(), APPROVING))).isGreaterThanOrEqualTo(300);
        assertThat(faults().get("waiting")).hasSize(2);
        post("/authorizations", VAULT, "{}");
        assertThat(faults().get("waiting")).as("a refused request uses none up").hasSize(2);
        call(HttpMethod.DELETE, "/demo/faults", GATEWAY, null);
        assertThat(millis(() -> authorize(reference(), order(), APPROVING))).isLessThan(300);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"kind\":\"explode\"}", "{\"kind\":\"slow_answer\"}", "{\"kind\":\"slow_answer\",\"delayMs\":7001}",
            "{\"kind\":\"lose_answer\",\"delayMs\":10}", "{\"kind\":\"lose_answer\",\"count\":21}", "{\"kind\":\"lose_answer\",\"x\":1}"})
    void faultsThatMakeNoSenseAreRefused(String body) {
        var answer = post("/demo/faults", GATEWAY, body);

        assertThat(answer.status()).isEqualTo(400);
        assertThat(answer.text("code")).isEqualTo("invalid-request");
        assertThat(faults().get("waiting")).isEmpty();
    }

    // ── Reversals ───────────────────────────────────────────────────────

    @Test
    void anApprovalIsReversedAndStaysReversed() {
        var reference = reference();
        var order = order();
        authorize(reference, order, APPROVING);

        for (int i = 0; i < 2; i++) {
            var answer = reverse(reference);
            assertThat(answer.status()).isEqualTo(200);
            assertThat(answer.text("status")).isEqualTo("reversed");
        }
        assertThat(authorize(reference, order, APPROVING).text("status")).isEqualTo("reversed");
        assertThat(call(HttpMethod.GET, "/demo/authorizations?order=" + order, GATEWAY, null).body().get("approvals").asInt())
                .isZero();
        assertThat(settles(reference)).isEmpty();
    }

    @Test
    void aReversalOfSomethingNeverReceivedRefusesItWhenItComes() {
        var reference = reference();

        assertThat(reverse(reference).status()).isEqualTo(404);
        var late = authorize(reference, order(), APPROVING);

        assertThat(late.status()).isEqualTo(200);
        assertThat(late.text("status")).isEqualTo("reversed");
        assertThat(inquire(reference).text("status")).isEqualTo("reversed");
        assertThat(inquire(reference).body().get("amount").isNull()).isTrue();
        assertThat(reverse(reference).status()).as("it was reversed").isEqualTo(200);
        assertThat(settles(reference)).isEmpty();
    }

    /** Whichever comes first, no money moves: the race between a late authorization and its reversal has one end. */
    @Test
    void anAuthorizationAndItsReversalAtOnceEndReversed() throws Exception {
        for (int round = 0; round < 20; round++) {
            var reference = reference();
            atOnce(2, i -> i == 0 ? authorize(reference, "pi_race", APPROVING) : reverse(reference));
            assertThat(inquire(reference).text("status")).isEqualTo("reversed");
        }
    }

    // ── Settlement files ────────────────────────────────────────────────

    @Test
    void theFileHasTheDaysApprovalsAndOnlyThose() {
        var day = LocalDate.of(2026, 3, 4);
        var first = approvedAt("2026-03-04T00:00:00Z");
        var last = approvedAt("2026-03-04T23:59:59.999999Z");
        var before = approvedAt("2026-03-03T23:59:59.999999Z");
        var after = approvedAt("2026-03-05T00:00:00Z");

        var file = file(day);

        assertThat(file.text("date")).isEqualTo("2026-03-04");
        assertThat(file.text("cutoff")).isEqualTo("2026-03-05T00:00:00Z");
        assertThat(file.body().get("lines")).extracting(l -> l.get("reference").asString()).containsExactly(first, last)
                .doesNotContain(before, after);
        assertThat(file.body().get("lines").get(0).propertyNames()).containsExactlyInAnyOrder("reference", "order",
                "merchant", "amount", "currency", "authCode", "at");
    }

    @Test
    void todaysFileReachesUntilNow() {
        var today = LocalDate.now(ZoneOffset.UTC);
        var cutoff = Instant.parse(file(today).text("cutoff"));

        assertThat(cutoff).isBetween(Instant.now().minusSeconds(5), Instant.now());
        assertThat(call(HttpMethod.GET, "/settlement-files/yesterday", RECONCILIATION, null).status()).isEqualTo(400);
    }

    @Test
    void anApprovalCanBeLeftOutOrSettledDifferentlyAndPutBack() {
        var reference = reference();
        authorize(reference, order(), APPROVING);

        assertThat(settle(reference, "{\"included\":false,\"amount\":null}").body().get("settlement"))
                .isEqualTo(JSON.readTree("{\"included\":false,\"amount\":null}"));
        assertThat(settles(reference)).isEmpty();
        settle(reference, "{\"included\":true,\"amount\":1250}");
        assertThat(settles(reference)).containsExactly(1250L);
        settle(reference, "{\"included\":true,\"amount\":null}");
        assertThat(settles(reference)).containsExactly(1300L);

        assertThat(settle(reference, "{\"included\":true}").status()).as("the whole replacement").isEqualTo(400);
        assertThat(settle(reference, "{\"included\":true,\"amount\":0}").status()).isEqualTo(400);
        assertThat(settle(reference(), "{\"included\":true,\"amount\":null}").status()).isEqualTo(404);
        var declined = reference();
        authorize(declined, order(), "4000000000000002");
        var refused = settle(declined, "{\"included\":false,\"amount\":null}");
        assertThat(refused.status()).isEqualTo(409);
        assertThat(refused.text("code")).isEqualTo("authorization-not-settling");
    }

    @Test
    void recordsAreListedNewestFirst() {
        var order = order();
        var first = reference();
        var second = reference();
        authorize(first, order, "4000000000000002");
        authorize(second, order, APPROVING);

        var page = call(HttpMethod.GET, "/demo/authorizations?order=" + order, GATEWAY, null).body();
        assertThat(page.get("items")).extracting(i -> i.get("reference").asString()).containsExactly(second, first);
        assertThat(page.get("items").get(0).get("settlement")).isEqualTo(JSON.readTree("{\"included\":true,\"amount\":null}"));
        assertThat(call(HttpMethod.GET, "/demo/authorizations", GATEWAY, null).body().get("items").get(0)
                .get("reference").asString()).isEqualTo(second);
    }

    @Test
    void eachCallerHasItsOwnPaths() {
        assertThat(post("/authorizations", RECONCILIATION, "{}").status()).isEqualTo(403);
        assertThat(call(HttpMethod.GET, "/demo/faults", VAULT, null).status()).isEqualTo(403);
        assertThat(call(HttpMethod.GET, "/inquiries/x", GATEWAY, null).status()).isEqualTo(403);
    }

    // ── Helpers ─────────────────────────────────────────────────────────

    private interface Call {
        Answer number(int i);
    }

    private static List<Answer> atOnce(int calls, Call call) throws Exception {
        var start = new CountDownLatch(1);
        var futures = new ArrayList<Future<Answer>>();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < calls; i++) {
                int number = i;
                futures.add(executor.submit(() -> {
                    start.await();
                    return call.number(number);
                }));
            }
            start.countDown();
        }
        var answers = new ArrayList<Answer>();
        for (var future : futures) {
            answers.add(future.get());
        }
        return answers;
    }

    private static long millis(Runnable call) {
        long started = System.nanoTime();
        call.run();
        return Duration.ofNanos(System.nanoTime() - started).toMillis();
    }

    private static String reference() {
        return "tx_" + String.format("%024d", ThreadLocalRandom.current().nextLong(Long.MAX_VALUE));
    }

    private static String order() {
        return "pi_" + String.format("%024d", ThreadLocalRandom.current().nextLong(Long.MAX_VALUE));
    }

    private String approvedAt(String at) {
        var reference = reference();
        jdbc.sql("""
                INSERT INTO authorizations (reference, order_id, merchant, last4, amount, currency, status, auth_code, at)
                VALUES (?, 'pi_x', 'm_x', '4242', 100, 'usd', 'approved', '000000', ?::timestamptz)""")
                .params(reference, at).update();
        return reference;
    }

    private long count(String column, String value) {
        return jdbc.sql("SELECT count(*) FROM authorizations WHERE " + column + " = ?").param(value).query(Long.class).single();
    }

    private static String authorization(String reference, String order, String pan) {
        return JSON.writeValueAsString(Map.of("reference", reference, "order", order, "merchant", "m_1", "pan", pan,
                "expMonth", 12, "expYear", 2040, "amount", 1300, "currency", "usd"));
    }

    private Answer authorize(String reference, String order, String pan) {
        return post("/authorizations", VAULT, authorization(reference, order, pan));
    }

    private Answer inquire(String reference) {
        return call(HttpMethod.GET, "/inquiries/" + reference, RECONCILIATION, null);
    }

    private Answer reverse(String reference) {
        return post("/reversals", RECONCILIATION, "{\"reference\":\"" + reference + "\"}");
    }

    private Answer settle(String reference, String body) {
        return call(HttpMethod.PUT, "/demo/authorizations/" + reference + "/settlement", GATEWAY, body);
    }

    private Answer file(LocalDate date) {
        return call(HttpMethod.GET, "/settlement-files/" + date, RECONCILIATION, null);
    }

    private List<Long> settles(String reference) {
        var amounts = new ArrayList<Long>();
        for (var line : file(LocalDate.now(ZoneOffset.UTC)).body().get("lines")) {
            if (line.get("reference").asString().equals(reference)) {
                amounts.add(line.get("amount").asLong());
            }
        }
        return amounts;
    }

    private void fault(String body) {
        assertThat(post("/demo/faults", GATEWAY, body).status()).isEqualTo(200);
    }

    private JsonNode faults() {
        return call(HttpMethod.GET, "/demo/faults", GATEWAY, null).body();
    }

    private Answer post(String path, String caller, String body) {
        return call(HttpMethod.POST, path, caller, body);
    }

    private Answer call(HttpMethod method, String path, String caller, String body) {
        var request = RestClient.create("http://127.0.0.1:" + port).method(method).uri(path).header("X-Caller-Token", caller);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).body(body);
        }
        var response = request.retrieve().onStatus(s -> true, (r, a) -> { }).toEntity(String.class);
        return new Answer(response.getStatusCode().value(),
                response.getBody() == null ? null : JSON.readTree(response.getBody()));
    }

    private RestClient impatient() {
        var requests = new JdkClientHttpRequestFactory();
        requests.setReadTimeout(Duration.ofMillis(300));
        return RestClient.builder().baseUrl("http://127.0.0.1:" + port).requestFactory(requests).build();
    }
}
