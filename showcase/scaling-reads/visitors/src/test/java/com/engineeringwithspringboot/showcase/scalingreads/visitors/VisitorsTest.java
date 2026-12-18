package com.engineeringwithspringboot.showcase.scalingreads.visitors;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/**
 * The visitors against a stand-in for the app: product 7 is answered from the cache, product 8 always with the page from
 * before every review (what must be noticed), product 9 is refused as busy, product 10 as unavailable, and for product 11
 * the answers are empty.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "management.server.port=0", "management.tracing.export.enabled=false", "LOG_FORMAT="})
class VisitorsTest {

    private static final AtomicLong VERSION = new AtomicLong(1);
    private static final AtomicInteger READS = new AtomicInteger();
    private static final Set<String> REVIEWERS = ConcurrentHashMap.newKeySet();
    private static final HttpServer APP = app();

    @LocalServerPort
    int port;

    private static HttpServer app() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 500);
            server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            server.createContext("/", exchange -> {
                var path = exchange.getRequestURI().getPath();
                exchange.getRequestBody().readAllBytes();
                if (path.contains("/11")) {
                    exchange.sendResponseHeaders(200, -1);
                    exchange.close();
                    return;
                }
                int status = path.endsWith("/9") || path.endsWith("/10") ? 503 : 200;
                String body;
                if (exchange.getRequestMethod().equals("PUT")) {
                    REVIEWERS.add(path);
                    body = "{\"version\":" + VERSION.incrementAndGet() + "}";
                } else if (status == 503) {
                    body = "{\"code\":\"" + (path.endsWith("/9") ? "busy" : "database-unavailable") + "\",\"detail\":\"no\"}";
                } else {
                    int n = READS.incrementAndGet();
                    body = "{\"product\":{\"version\":%d},\"served\":{\"from\":\"cache\",\"copy\":%d,\"answeredBy\":\"app-%d\"}}"
                            .formatted(path.endsWith("/8") ? 1 : VERSION.get(), 1 + n % 8, 1 + n % 2);
                }
                exchange.getResponseHeaders().add("Content-Type", status < 300 ? "application/json" : "application/problem+json");
                exchange.sendResponseHeaders(status, body.length());
                exchange.getResponseBody().write(body.getBytes(UTF_8));
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("APP_URL", () -> "http://127.0.0.1:" + APP.getAddress().getPort());
    }

    @AfterAll
    static void stop() {
        APP.stop(0);
    }

    @Test
    void everybodyAtOnceIsCountedByAnswerCopyAndInstance() {
        var run = play(Map.of("scenario", "at-once", "productId", 7, "visitors", 160));
        assertThat(run.told()).containsEntry("cache", 160).containsEntry("rebuilt", 0).containsEntry("error", 0);
        assertThat(run.copies()).hasSize(8).allSatisfy((copy, reads) -> assertThat(reads).isEqualTo(20));
        assertThat(run.instances()).isEqualTo(Map.of("app-1", 80, "app-2", 80));
    }

    @Test
    void refusalsAreToldApart() {
        assertThat(play(Map.of("scenario", "at-once", "productId", 9, "visitors", 5)).told()).containsEntry("busy", 5);
        var unavailable = play(Map.of("scenario", "at-once", "productId", 10, "visitors", 5));
        assertThat(unavailable.told()).containsEntry("error", 5);
        assertThat(unavailable.errors()).isEqualTo(Map.of("database-unavailable: no", 5));
    }

    @Test
    void aStreamComesOnTimeAndNoticesPagesOlderThanAConfirmedReview() {
        var fresh = play(Map.of("scenario", "stream", "productId", 7, "readsPerSecond", 100, "seconds", 3, "reviewEverySeconds", 1));
        assertThat(fresh.answered()).isEqualTo(300);
        assertThat(fresh.reviewsConfirmed()).isEqualTo(3);
        assertThat(fresh.olderThanConfirmed()).isZero();
        assertThat(Duration.between(fresh.startedAt(), fresh.finishedAt())).isBetween(Duration.ofMillis(2_900), Duration.ofSeconds(5));
        assertThat(REVIEWERS).as("somebody new each time").hasSize(3);

        var stale = play(Map.of("scenario", "stream", "productId", 8, "readsPerSecond", 100, "seconds", 2, "reviewEverySeconds", 1));
        assertThat(stale.olderThanConfirmed()).as("everyone who asked after the first review, 0.5 s in").isBetween(120, 160);
    }

    @Test
    void emptyAnswersAreCountedAsErrors() {
        var run = play(Map.of("scenario", "stream", "productId", 11, "readsPerSecond", 10, "seconds", 2, "reviewEverySeconds", 1));
        assertThat(run.told()).containsEntry("error", 20);
        assertThat(run.errors()).isEqualTo(Map.of("an empty answer", 20, "review: an empty answer", 2));
    }

    @Test
    void refusesACrowdThatIsTooLarge() {
        assertThatThrownBy(() -> play(Map.of("scenario", "at-once", "productId", 7, "visitors", 301)))
                .isInstanceOf(HttpClientErrorException.BadRequest.class).hasMessageContaining("visitors");
    }

    private Run.View play(Map<String, Object> what) {
        var http = RestClient.create("http://127.0.0.1:" + port);
        var id = http.post().uri("/runs").contentType(MediaType.APPLICATION_JSON).body(what).retrieve().body(Run.View.class).id();
        return Awaitility.await().atMost(Duration.ofSeconds(20)).until(
                () -> http.get().uri("/runs/{id}", id).retrieve().body(Run.View.class), Run.View::done);
    }
}
