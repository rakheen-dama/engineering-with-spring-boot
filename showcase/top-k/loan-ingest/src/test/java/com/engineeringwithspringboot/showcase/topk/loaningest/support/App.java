package com.engineeringwithspringboot.showcase.topk.loaningest.support;

import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.topk.loaningest.LoanIngestApplication;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;

/**
 * The service as it runs, configured by its variables only, and called as the gateway calls it for a desk. Without a Kafka,
 * unless it is given one. On 127.0.0.1, or another process may have its port there.
 */
public final class App implements AutoCloseable {

    public static final String TOKEN = "test-token-of-loan-ingest";
    private static final AtomicInteger INSTANCES = new AtomicInteger(100);
    private static App shared;

    public record Reply(int status, java.net.http.HttpHeaders headers, String text, long millis) {

        public JsonNode body() {
            return Contract.JSON.readTree(text);
        }

        public String code() {
            return body().path("code").asString(null);
        }
    }

    public final ConfigurableApplicationContext context;
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build();

    /** @param more {@code NAME=value}, instead of the usual ones; {@code NAME} alone: a variable that isn't set */
    public App(String... more) {
        var settings = new ArrayList<>(List.of("--PORT=0", "--MANAGEMENT_PORT=0", "--server.address=127.0.0.1",
                "--management.server.address=127.0.0.1", "--management.tracing.export.enabled=false", "--LOG_FORMAT=",
                "--KAFKA_BOOTSTRAP_SERVERS=127.0.0.1:1", "--INGEST_INSTANCE=" + INSTANCES.incrementAndGet(),
                "--DESK_PASS_KEY=" + Passes.KEY, "--BLOCKED_DESKS=desk-13, desk-14",
                "--GATEWAY_TO_INGEST_TOKEN=" + TOKEN));
        for (var setting : more) {
            var name = setting.split("=", 2)[0];
            settings.removeIf(usual -> usual.startsWith("--" + name + "="));
            if (!setting.equals(name)) {
                settings.add("--" + setting);
            }
        }
        context = new SpringApplicationBuilder(LoanIngestApplication.class).properties("spring.config.name=" + LoanIngestApplication.CONFIG_NAME)
                .run(settings.toArray(String[]::new));
    }

    /** One for all tests that only hand in, on the shared Kafka and its topic {@code loans}. Closed with the JVM. */
    public static synchronized App shared() {
        if (shared == null) {
            shared = new App("KAFKA_BOOTSTRAP_SERVERS=" + Kafka.shared().address()).awaitReady();
        }
        return shared;
    }

    public App awaitReady() {
        await("ready").atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(20)).until(this::ready);
        return this;
    }

    public boolean ready() {
        return manage("/actuator/health/readiness").statusCode() == 200;
    }

    /** What a desk sends: its pass, the key, and loans of these titles, all lent just now. */
    public Reply handIn(String desk, String key, String... titles) {
        return post(Passes.of(desk), key, loans(titles));
    }

    public Reply post(String pass, String key, String body) {
        return send(request("/v1/loans").header("Authorization", "Bearer " + pass).header("Idempotency-Key", key)
                .header("Content-Type", "application/json").POST(BodyPublishers.ofString(body)));
    }

    /** As the gateway asks, with nothing but its token. */
    public HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(uri("local.server.port", path)).timeout(Duration.ofSeconds(20)).header("X-Caller-Token", TOKEN);
    }

    public Reply send(HttpRequest.Builder request) {
        long began = System.nanoTime();
        var answer = exchange(request.build());
        return new Reply(answer.statusCode(), answer.headers(), answer.body(), (System.nanoTime() - began) / 1_000_000);
    }

    public static String loans(String... titles) {
        var lentAt = Instant.now();
        var loans = new ArrayList<String>();
        for (var title : titles) {
            loans.add(loan(title, lentAt.toString()));
        }
        return "{\"loans\":[" + String.join(",", loans) + "]}";
    }

    public static String loan(String title, String lentAt) {
        return Contract.JSON.writeValueAsString(Contract.JSON.createObjectNode().put("titleId", title).put("loanedAt", lentAt));
    }

    /** Titles that no other test uses. */
    public static String[] titles(int n) {
        var some = UUID.randomUUID().toString().substring(0, 8);
        var titles = new String[n];
        for (int i = 0; i < n; i++) {
            titles[i] = "t-" + some + "-" + i;
        }
        return titles;
    }

    public HttpResponse<String> get(String path) {
        return exchange(HttpRequest.newBuilder(uri("local.server.port", path)).timeout(Duration.ofSeconds(10)).build());
    }

    /** From its actuator, on the port of its own. */
    public HttpResponse<String> manage(String path) {
        return exchange(HttpRequest.newBuilder(uri("local.management.port", path)).timeout(Duration.ofSeconds(10)).build());
    }

    public int port() {
        return context.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
    }

    private URI uri(String port, String path) {
        return URI.create("http://127.0.0.1:" + context.getEnvironment().getRequiredProperty(port) + path);
    }

    private HttpResponse<String> exchange(HttpRequest request) {
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void close() {
        context.close();
        http.close();
    }
}
