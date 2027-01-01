package com.engineeringwithspringboot.showcase.dashboard;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The whole dashboard against a fake machine ({@link FakeShowcase}): the argv it runs, what it refuses (and that a
 * refusal runs nothing), the one-app rule, the cleanup after a failed start, and loopback-only binding.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.config.name=dashboard", "management.server.port=0"})
class DashboardIntegrationTest {

    static final FakeShowcase fake = FakeShowcase.create();

    @DynamicPropertySource
    static void machine(DynamicPropertyRegistry registry) {
        registry.add("dashboard.root", fake.repo::toString);
        registry.add("dashboard.path-prepend", fake.bin::toString);
        registry.add("dashboard.local-entry", () -> "http://127.0.0.1:1");
        registry.add("dashboard.k3d-gateway", () -> "http://127.0.0.1:1");
        registry.add("dashboard.state-cache", () -> "1ms");
        registry.add("dashboard.kill-grace", () -> "1s");
        registry.add("dashboard.timeouts.up-local", () -> "20s");
    }

    @LocalServerPort
    int port;

    @Autowired
    ObjectMapper json;

    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void nothingRuns() throws Exception {
        awaitIdle();
        for (var f : List.of("local-webhooks", "local-other", "k3d-webhooks", "k3d-running", "fail-build", "fail-up", "slow",
                "docker-down", "compose-ls-fails", "helm-fails", "scripts.log")) {
            fake.set(f, false);
        }
    }

    @AfterEach
    void release() throws Exception {
        fake.set("slow", false);
        awaitIdle();
    }

    /**
     * In the image every file has the same date, whatever the build: a browser that is told "not modified" by it keeps the page of
     * the build before, even after a reload. What is in the file decides.
     */
    @Test
    void aFileFromAnotherBuildIsNotTakenForThisOne() throws Exception {
        var page = file("/");
        assertThat(page.headers().firstValue("Cache-Control")).hasValue("no-cache");
        var script = Pattern.compile("/assets/[^\"]+\\.js").matcher(page.body()).results().findFirst().orElseThrow().group();
        assertThat(file(script).headers().firstValue("Cache-Control")).hasValue("max-age=31536000, public, immutable");

        for (var file : List.of("/", "/favicon.svg", script)) {
            var now = file(file);
            assertThat(now.headers().firstValue("Last-Modified")).as(file).isEmpty();
            var byDate = file(file, "If-Modified-Since", "Fri, 01 Jan 2100 00:00:00 GMT");
            assertThat(byDate.statusCode()).as(file + ", kept with a date").isEqualTo(200);
            assertThat(byDate.body()).as(file).isEqualTo(now.body());
        }
        for (var file : List.of("/", "/favicon.svg")) {
            var tag = file(file).headers().firstValue("ETag").orElse("none");
            assertThat(file(file, "If-None-Match", tag).statusCode()).as(file + ", kept from this build").isEqualTo(304);
            assertThat(file(file, "If-None-Match", "\"another-build\"").statusCode()).as(file + ", kept from another").isEqualTo(200);
        }
        assertThat(file("/assets/old-file.js").statusCode()).isEqualTo(404);
    }

    private HttpResponse<String> file(String path, String... headers) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        for (int i = 0; i < headers.length; i += 2) {
            request.header(headers[i], headers[i + 1]);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    // ── starting and stopping ───────────────────────────────────────────────

    @Test
    void startRunsTheAppsScriptAndTheStateFollowsTheTools() throws Exception {
        var started = post("/api/apps/webhooks/start", Map.of("env", "local", "replace", false, "build", false));
        assertThat(started.statusCode()).isEqualTo(202);
        var action = awaitAction(read(started).path("actionId").asString());

        assertThat(action.path("state").asString()).isEqualTo("succeeded");
        assertThat(action.path("command").asString()).isEqualTo("showcase/webhooks/run.sh up --no-build");
        assertThat(fake.log("scripts.log")).containsExactly("webhooks/run.sh up --no-build");
        assertThat(texts(action.path("output"))).contains("webhooks is up");

        var state = read(get("/api/state"));
        assertThat(state.path("running")).hasSize(1);
        var running = state.path("running").get(0);
        assertThat(running.path("id").asString()).isEqualTo("webhooks");
        assertThat(running.path("env").asString()).isEqualTo("local");
        assertThat(running.path("parts")).hasSize(2);
        assertThat(running.path("links").path("ui").asString()).isEqualTo("http://127.0.0.1:1");
        assertThat(state.path("violation").asBoolean()).isFalse();

        var stopped = post("/api/apps/webhooks/stop", Map.of("env", "local"));
        assertThat(awaitAction(read(stopped).path("actionId").asString()).path("state").asString()).isEqualTo("succeeded");
        assertThat(read(get("/api/state")).path("running")).isEmpty();
    }

    @Test
    void anotherAppRunningMeansConfirmFirstThenReplace() throws Exception {
        fake.set("local-webhooks", true);
        var before = actionIds();

        var refused = post("/api/apps/webhooks/start", Map.of("env", "k3d", "replace", false, "build", false));
        assertThat(refused.statusCode()).isEqualTo(409);
        assertThat(read(refused).path("running").get(0).asString()).isEqualTo("webhooks (local)");
        assertThat(fake.log("scripts.log")).isEmpty();
        assertThat(actionIds()).isEqualTo(before);

        var replaced = post("/api/apps/webhooks/start", Map.of("env", "k3d", "replace", true, "build", false));
        assertThat(replaced.statusCode()).isEqualTo(202);
        awaitAction(read(replaced).path("actionId").asString());
        assertThat(fake.log("scripts.log")).containsExactly("webhooks/deploy/k3d.sh up --replace --no-build");
        assertThat(fake.has("local-webhooks")).isFalse();
        assertThat(fake.has("k3d-webhooks")).isTrue();

        fake.set("k3d-running", true);
        var state = read(get("/api/state"));
        assertThat(state.path("running")).hasSize(1);
        assertThat(state.path("running").get(0).path("env").asString()).isEqualTo("k3d");
        assertThat(state.path("running").get(0).path("parts").get(0).path("memBytes").asLong()).isEqualTo(201L * 1024 * 1024);
        assertThat(state.path("k3d").path("operators").path("eg").asBoolean()).isTrue();
    }

    @Test
    void twoAppsRunningAtOnceIsShownAsAViolation() throws Exception {
        fake.set("local-webhooks", true);
        fake.set("local-other", true);
        var state = read(get("/api/state"));
        assertThat(state.path("running")).hasSize(2);
        assertThat(state.path("violation").asBoolean()).isTrue();
    }

    @Test
    void aStartThatFailsIsCleanedUpInTheSameAction() throws Exception {
        fake.set("fail-up", true);
        var started = post("/api/apps/webhooks/start", Map.of("env", "local", "replace", false, "build", false));
        var action = awaitAction(read(started).path("actionId").asString());

        assertThat(action.path("state").asString()).isEqualTo("failed");
        assertThat(action.path("exitCode").asInt()).isEqualTo(1);
        assertThat(action.path("cleanup").path("exitCode").asInt()).isZero();
        assertThat(texts(action.path("output"))).contains(
                "Error: Bind for 127.0.0.1:31120 failed: port is already allocated",
                "$ docker compose -p showcase-webhooks logs --no-color --tail 200",
                "postgres-1 | FATAL: could not bind",
                "$ showcase/webhooks/run.sh down",
                "stopped webhooks");
        assertThat(fake.log("scripts.log")).containsExactly("webhooks/run.sh up --no-build", "webhooks/run.sh down");
    }

    /** A start of an app that already runs there, failing while it still builds: the running app is left alone. */
    @Test
    void aStartThatFailsBeforeItDeploysLeavesTheRunningAppAlone() throws Exception {
        for (var env : List.of("local", "k3d")) {
            fake.set("scripts.log", false);
            fake.set("k3d-running", env.equals("k3d"));
            fake.set(env + "-webhooks", true);
            fake.set("fail-build", true);
            var started = post("/api/apps/webhooks/start", Map.of("env", env, "replace", false, "build", true));
            var action = awaitAction(read(started).path("actionId").asString());

            assertThat(action.path("state").asString()).as(env).isEqualTo("failed");
            assertThat(action.path("cleanup").isNull()).as(env).isTrue();
            assertThat(texts(action.path("output"))).as(env).anyMatch(l -> l.startsWith("── no cleanup: webhooks (" + env + ")"));
            assertThat(fake.log("scripts.log")).as(env).hasSize(1).first().asString().endsWith(" up");
            assertThat(fake.has(env + "-webhooks")).as(env).isTrue();
            fake.set(env + "-webhooks", false);
        }
    }

    @Test
    void aStartCancelledBeforeItDeploysLeavesTheRunningAppAlone() throws Exception {
        fake.set("local-webhooks", true);
        fake.set("slow", true);
        var id = read(post("/api/apps/webhooks/start", Map.of("env", "local", "replace", false, "build", true)))
                .path("actionId").asString();
        eventually(() -> fake.log("scripts.log").contains("webhooks/run.sh up"), "the start to begin");
        assertThat(post("/api/actions/" + id + "/cancel", Map.of()).statusCode()).isEqualTo(202);

        assertThat(awaitAction(id).path("state").asString()).isEqualTo("cancelled");
        assertThat(fake.log("scripts.log")).containsExactly("webhooks/run.sh up");
        assertThat(fake.has("local-webhooks")).isTrue();
    }

    /** Once the script has begun to change the app, a failure is cleaned up, running before or not. */
    @Test
    void aStartThatFailsAfterItBeganToDeployIsCleanedUpEvenIfTheAppRanBefore() throws Exception {
        fake.set("local-webhooks", true);
        fake.set("fail-up", true);
        var started = post("/api/apps/webhooks/start", Map.of("env", "local", "replace", false, "build", true));
        var action = awaitAction(read(started).path("actionId").asString());

        assertThat(action.path("cleanup").path("exitCode").asInt()).isZero();
        assertThat(fake.log("scripts.log")).containsExactly("webhooks/run.sh up", "webhooks/run.sh down");
    }

    /** Not running before: every failed start is cleaned up, one that never reached the deployment too. */
    @Test
    void aFailedBuildOfAnAppThatDidNotRunIsCleanedUpAsBefore() throws Exception {
        fake.set("fail-build", true);
        var started = post("/api/apps/webhooks/start", Map.of("env", "local", "replace", false, "build", true));
        awaitAction(read(started).path("actionId").asString());

        assertThat(fake.log("scripts.log")).containsExactly("webhooks/run.sh up", "webhooks/run.sh down");
    }

    @Test
    void oneActionAtATime() throws Exception {
        fake.set("slow", true);
        var first = post("/api/apps/webhooks/start", Map.of("env", "local", "replace", false, "build", false));
        assertThat(first.statusCode()).isEqualTo(202);

        var second = post("/api/apps/other/start", Map.of("env", "local", "replace", true, "build", false));
        assertThat(second.statusCode()).isEqualTo(409);
        assertThat(read(second).path("runningAction").path("app").asString()).isEqualTo("webhooks");
        assertThat(post("/api/platform/up", Map.of()).statusCode()).isEqualTo(409);

        fake.set("slow", false);
        awaitAction(read(first).path("actionId").asString());
        assertThat(fake.log("scripts.log")).containsExactly("webhooks/run.sh up --no-build");
    }

    @Test
    void cancelStopsTheStartAndCleansUp() throws Exception {
        fake.set("slow", true);
        var id = read(post("/api/apps/webhooks/start", Map.of("env", "local", "replace", false, "build", false)))
                .path("actionId").asString();
        eventually(() -> fake.log("scripts.log").contains("webhooks/run.sh up --no-build"), "the start to begin");
        assertThat(post("/api/actions/" + id + "/cancel", Map.of()).statusCode()).isEqualTo(202);
        var action = awaitAction(id);

        assertThat(action.path("state").asString()).isEqualTo("cancelled");
        assertThat(action.path("cleanup").path("exitCode").asInt()).isZero();
        assertThat(fake.log("scripts.log")).containsExactly("webhooks/run.sh up --no-build", "webhooks/run.sh down");
    }

    /** A listing that fails is not "nothing runs": a start, and a cluster stop, are refused until the tools answer. */
    @Test
    void whenTheDashboardCantTellWhatRunsItRefusesToStartOrStopTheCluster() throws Exception {
        var before = actionIds();
        fake.set("compose-ls-fails", true);
        var start = post("/api/apps/webhooks/start", Map.of("env", "local", "replace", false, "build", false));
        assertProblem(start, 503);
        assertThat(read(start).path("detail").asString()).contains("docker compose ls");
        assertProblem(post("/api/apps/webhooks/start", Map.of("env", "local", "replace", true, "build", false)), 503);

        fake.set("compose-ls-fails", false);
        fake.set("k3d-running", true);
        fake.set("helm-fails", true);
        assertProblem(post("/api/apps/webhooks/start", Map.of("env", "local", "replace", false, "build", false)), 503);
        assertProblem(post("/api/platform/down", Map.of()), 503);

        assertThat(fake.log("scripts.log")).isEmpty();
        assertThat(actionIds()).isEqualTo(before);
    }

    /** The cluster running (its marker) is no app: a start beside it needs no replace and leaves it running. */
    @Test
    void aRunningClusterIsNotAnAppToReplace() throws Exception {
        fake.set("k3d-running", true);
        var started = post("/api/apps/webhooks/start", Map.of("env", "local", "replace", false, "build", false));
        assertThat(started.statusCode()).isEqualTo(202);
        assertThat(awaitAction(read(started).path("actionId").asString()).path("state").asString()).isEqualTo("succeeded");
        assertThat(fake.has("k3d-running")).isTrue();
    }

    @Test
    void stoppingTheClusterIsRefusedWhileAnAppRunsOnIt() throws Exception {
        fake.set("k3d-running", true);
        fake.set("k3d-webhooks", true);
        var refused = post("/api/platform/down", Map.of());
        assertThat(refused.statusCode()).isEqualTo(409);
        assertThat(fake.log("scripts.log")).isEmpty();
    }

    @Test
    void theActionsOutputStreamsAsServerSentEvents() throws Exception {
        var id = read(post("/api/apps/webhooks/start", Map.of("env", "local", "replace", false, "build", false)))
                .path("actionId").asString();
        var body = http.send(request("/api/actions/" + id + "/stream").GET().build(), HttpResponse.BodyHandlers.ofString());

        assertThat(body.headers().firstValue("Content-Type").orElse("")).startsWith("text/event-stream");
        assertThat(body.body()).contains("event:line", "webhooks is up", "event:end", "\"state\":\"succeeded\"");
    }

    @Test
    void aLogTailEndsWhenItsViewerGoesAway() throws Exception {
        fake.set("tail.pid", false);
        var response = http.send(request("/api/apps/webhooks/logs/stream?env=local").GET().build(),
                HttpResponse.BodyHandlers.ofInputStream());
        try (var body = response.body()) {
            var first = new String(body.readNBytes(200), java.nio.charset.StandardCharsets.UTF_8);
            assertThat(first).contains("event:line");
        }
        eventually(() -> fake.has("tail.pid"), "the tail to start");
        var pid = Long.parseLong(java.nio.file.Files.readString(fake.state.resolve("tail.pid")).strip());
        eventually(() -> ProcessHandle.of(pid).map(p -> !p.isAlive()).orElse(true), "the tail process to be killed");
    }

    @Test
    void documentsAreMarkdownWhateverThePageAccepts() throws Exception {
        var response = http.send(request("/api/apps/webhooks/docs/README")
                .header("Accept", "application/json, text/markdown;q=0.9").GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("text/markdown");
        var missing = http.send(request("/api/apps/webhooks/docs/ORIGIN").header("Accept", "application/json").GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertProblem(missing, 404);
    }

    // ── refusals run nothing ─────────────────────────────────────────────────

    @Test
    void refusedRequestsRunNothing() throws Exception {
        var before = actionIds();
        var start = Map.<String, Object>of("env", "local", "replace", true, "build", false);
        assertProblem(post("/api/apps/nope/start", start), 404);
        assertProblem(post("/api/apps/escape/start", start), 422);
        assertProblem(post("/api/apps/planned/start", start), 422);
        assertProblem(post("/api/apps/webhooks/start", Map.of("env", "prod", "replace", false, "build", false)), 400);
        assertProblem(post("/api/apps/webhooks/start", Map.of("env", "local", "replace", "yes", "build", false)), 400);
        assertProblem(post("/api/apps/webhooks/start", Map.of("env", "local", "rm", "-rf")), 400);
        assertProblem(post("/api/apps/..%2Fwebhooks/start", start), 400);
        assertProblem(post("/api/apps/%2e%2e/start", start), 400);
        assertProblem(post("/api/apps/webhooks;x=1/start", start), 400);
        assertProblem(post("/api/platform/delete", Map.of()), 404);

        assertProblem(send("POST", "/api/apps/webhooks/start", start, "http://evil.example", "1", null), 403);
        assertProblem(send("POST", "/api/apps/webhooks/start", start, origin(), null, null), 403);
        assertProblem(send("POST", "/api/apps/webhooks/start", start, null, "1", null), 403);
        assertProblem(send("GET", "/api/state", null, null, null, "evil.localhost:" + port), 421);
        assertProblem(send("POST", "/api/apps/webhooks/start", start, origin(), "1", "evil.example"), 421);

        assertThat(fake.log("scripts.log")).isEmpty();
        assertThat(fake.has("escaped")).isFalse();
        assertThat(actionIds()).isEqualTo(before);
    }

    @Test
    void documentsAreServedFromAFixedList() throws Exception {
        var readme = get("/api/apps/webhooks/docs/README");
        assertThat(readme.statusCode()).isEqualTo(200);
        assertThat(readme.headers().firstValue("Content-Type").orElse("")).startsWith("text/markdown");
        assertThat(readme.body()).startsWith("# Hookline");
        assertProblem(get("/api/apps/webhooks/docs/catalog"), 404);

        var webhooks = read(get("/api/catalog")).path("apps").get(0);
        assertThat(webhooks.path("lessonUrl").asString()).isEqualTo("https://example.test/repo/tree/main/system-designs/webhooks");
        assertThat(webhooks.path("canRunLocal").asBoolean()).isTrue();
        assertThat(webhooks.path("canRunK3d").asBoolean()).isTrue();
        assertThat(webhooks.path("imagesPresent").asBoolean()).isTrue();
        assertThat(webhooks.path("qa").path("badge").asString()).isEqualTo("8/8");
        assertThat(webhooks.path("docs")).hasSize(2);
    }

    @Test
    void securityHeadersOnEveryAnswer() throws Exception {
        for (var path : List.of("/api/state", "/api/apps/nope/docs/README", "/")) {
            var response = get(path);
            assertThat(response.headers().firstValue("X-Frame-Options")).contains("DENY");
            assertThat(response.headers().firstValue("Content-Security-Policy").orElse("")).contains("default-src 'self'");
            assertThat(response.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
        }
    }

    @Test
    void itListensOnLoopbackOnly() throws Exception {
        var outside = NetworkInterface.networkInterfaces()
                .filter(i -> {
                    try {
                        return i.isUp() && !i.isLoopback();
                    } catch (java.net.SocketException e) {
                        return false;
                    }
                })
                .flatMap(NetworkInterface::inetAddresses)
                .filter(a -> a instanceof Inet4Address)
                .findFirst();
        Assumptions.assumeTrue(outside.isPresent(), "this machine has no non-loopback address to try");
        try (var socket = new Socket()) {
            socket.connect(new InetSocketAddress(outside.get(), port), 1000);
            org.junit.jupiter.api.Assertions.fail("the dashboard answered on " + outside.get());
        } catch (java.io.IOException expected) {
            // refused: it listens on 127.0.0.1 only
        }
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private String origin() {
        return "http://127.0.0.1:" + port;
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(30));
    }

    private HttpResponse<String> get(String path) throws Exception {
        return http.send(request(path).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String path, Map<String, ?> body) throws Exception {
        return send("POST", path, body, origin(), "1", null);
    }

    private HttpResponse<String> send(String method, String path, Map<String, ?> body, String origin, String header,
                                      String host) throws Exception {
        var request = request(path).method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        request.header("Content-Type", "application/json");
        if (origin != null) {
            request.header("Origin", origin);
        }
        if (header != null) {
            request.header("X-Showcase-Dashboard", header);
        }
        if (host != null) {
            request.header("Host", host);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode read(HttpResponse<String> response) {
        return json.readTree(response.body());
    }

    private void assertProblem(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
    }

    private JsonNode awaitAction(String id) throws Exception {
        var deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (System.nanoTime() < deadline) {
            var action = read(get("/api/actions/" + id));
            if (!action.path("state").asString().equals("running")) {
                return action;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("action " + id + " still running after 30 s");
    }

    private void awaitIdle() throws Exception {
        eventually(() -> {
            try {
                return read(get("/api/state")).path("action").isNull() || read(get("/api/state")).path("action").isMissingNode();
            } catch (Exception e) {
                return false;
            }
        }, "no action running");
    }

    private static void eventually(Supplier<Boolean> condition, String what) throws InterruptedException {
        var deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.get()) {
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("not within 30 s: " + what);
    }

    /** The ids of the actions so far (the history is shared by the tests of this context). */
    private List<String> actionIds() throws Exception {
        var ids = new java.util.ArrayList<String>();
        read(get("/api/actions")).forEach(a -> ids.add(a.path("id").asString()));
        return ids;
    }

    private static List<String> texts(JsonNode lines) {
        var result = new java.util.ArrayList<String>();
        lines.forEach(l -> result.add(l.path("text").asString()));
        return result;
    }
}
