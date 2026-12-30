package com.engineeringwithspringboot.showcase.uber.gateway;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.TestPropertySource;

/**
 * {@code /api/driver/push} is one answer that goes on for ten minutes (contracts/README.md, "Who owns what"): each piece is passed
 * on at once, nothing here ends it, and however many are open, everybody else is served as if there were none.
 */
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = {"API_MAX_CONCURRENT_REQUESTS=10", "API_MAX_REQUESTS_PER_SERVICE=4", "api.max-push-streams=6",
        "api.max-answer-time=1s"})
class PushStreamTest extends EdgeTest {

    private static final String PUSH = "/api/driver/push";
    private static final String END = "end";

    private final HttpClient http = HttpClient.newHttpClient();
    private final List<InputStream> open = new ArrayList<>();
    private final CountDownLatch release = new CountDownLatch(1);

    @AfterEach
    void hangUp() throws IOException {
        release.countDown();
        for (var stream : open) {
            stream.close();
        }
        http.shutdownNow();
    }

    @ParameterizedTest
    @ValueSource(strings = {"text/event-stream", "text/event-stream;charset=UTF-8"})
    void eachPieceIsPassedOnAtOnce(String type) throws IOException {
        var said = new LinkedBlockingQueue<String>();
        SERVICES.answer(Services.CITY, exchange -> say(exchange, type, said));

        said.add("event: ready\ndata: {}\n\n");
        var stream = open(port, "dee");
        assertThat(stream.statusCode()).isEqualTo(200);
        assertThat(stream.headers().firstValue("Content-Type").orElseThrow()).startsWith("text/event-stream");
        assertThat(stream.headers().allValues("Cache-Control")).containsExactly("no-store");
        for (var piece : List.of("event: ready\ndata: {}\n\n", ": beat\n\n", "event: offer\ndata: {\"offerId\":\"x\"}\n\n")) {
            if (!piece.startsWith("event: ready")) {
                said.add(piece);                                  // the city says nothing more until this has been read
            }
            assertThat(stream.body().readNBytes(piece.length())).asString(UTF_8).isEqualTo(piece);
        }
        said.add(END);
        assertThat(stream.body().read()).as("the city ends it").isEqualTo(-1);

        var forwarded = SERVICES.onlyOne();
        assertThat(forwarded.target()).isEqualTo(PUSH);
        assertThat(forwarded.headers().get("X-User-Id")).containsExactly("dee");
    }

    /** Longer than any other answer may take, which is 1 s here. */
    @Test
    void noLimitOnAWholeAnswerEndsIt() throws IOException {
        SERVICES.answer(Services.CITY, this::beat);
        var stream = open(port, "dee");
        long until = System.nanoTime() + Duration.ofSeconds(4).toNanos();
        while (System.nanoTime() < until) {
            assertThat(stream.body().readNBytes(8)).asString(UTF_8).isEqualTo(": beat\n\n");
        }
    }

    @Test
    void openStreamsTakeNobodysPlace() throws Exception {
        var arrived = new AtomicInteger();
        for (var service : Services.ROUTED) {
            SERVICES.answer(service, exchange -> {
                if (exchange.getRequestURI().getPath().equals(PUSH)) {
                    beat(exchange);
                } else {
                    arrived.incrementAndGet();
                    hold();
                    Services.json(exchange, 200, "{}");
                }
            });
        }
        for (int i = 0; i < 6; i++) {
            assertThat(open(port, "dee").statusCode()).isEqualTo(200);
        }
        var oneMore = get(PUSH, "eli");
        assertRefused(oneMore, 503, "busy");
        assertThat(oneMore.body()).contains("\"service\":\"city\"");
        assertThat(oneMore.headers().firstValue("Retry-After")).hasValue("1");

        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            try {                                                 // eight that wait, of ten places in all, and six streams
                var answers = IntStream.range(0, 4).boxed().flatMap(i -> List.of(threads.submit(() -> get("/api/rides", ADA)),
                        threads.submit(() -> get("/api/city", GWEN))).stream()).toList();
                await().atMost(Duration.ofSeconds(10)).until(() -> arrived.get() == 8);
                assertThat(get("/", null).statusCode()).isEqualTo(200);
                release.countDown();
                for (var answer : answers) {
                    assertThat(answer.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
                }
            } finally {
                release.countDown();
            }
        }
        hangUp();
        await("the places come back").atMost(Duration.ofSeconds(10)).until(() -> {
            try (var again = HttpClient.newHttpClient()) {
                var answer = again.send(ask(port, "dee"), BodyHandlers.ofInputStream());
                answer.body().close();
                again.shutdownNow();
                return answer.statusCode() == 200;
            }
        });
    }

    @Test
    void theCityHearsThatThePhoneHasGone() throws Exception {
        var gone = new CountDownLatch(1);
        SERVICES.answer(Services.CITY, exchange -> {
            try {
                beat(exchange);
            } catch (IOException e) {
                gone.countDown();
                throw e;
            }
        });
        var stream = open(port, "dee");
        assertThat(stream.body().read()).isPositive();
        hangUp();
        assertThat(gone.await(8, TimeUnit.SECONDS)).isTrue();
    }

    /** The phone opens it again; and somebody who reads the log finds one line, however many phones were listening. */
    @Test
    void aCityThatIsKilledEndsThemAndIsOneLineInTheLog(CapturedOutput log) throws IOException {
        SERVICES.answer(Services.CITY, exchange -> {
            begin(exchange);
            hold();
            throw new IOException("killed");                      // in the middle of a chunked answer
        });
        var streams = new ArrayList<HttpResponse<InputStream>>();
        for (int i = 0; i < 5; i++) {
            streams.add(open(port, "dee"));
            assertThat(streams.getLast().body().read()).isPositive();
        }
        release.countDown();
        for (var stream : streams) {
            stream.body().readAllBytes();                         // comes to an end
        }
        await().atMost(Duration.ofSeconds(5)).until(() -> log.getAll().contains("city isn't answering"));
        assertThat(log.getAll().lines().filter(line -> line.contains(" WARN ") || line.contains(" ERROR "))).singleElement().asString()
                .contains("city isn't answering", "city:push").doesNotContain("/api/");
        assertThat(log.getAll()).doesNotContain("\tat ");
    }

    /** 5 s without a byte: a beat comes every 2 s, so the city has frozen. */
    @Test
    void aStreamThatHasFallenSilentIsEnded() throws IOException {
        SERVICES.answer(Services.CITY, exchange -> {
            begin(exchange);
            hold();
        });
        var stream = open(port, "dee");
        long began = System.nanoTime();
        stream.body().readAllBytes();
        assertThat(Duration.ofNanos(System.nanoTime() - began)).isBetween(Duration.ofSeconds(4), Duration.ofSeconds(9));
    }

    /** A graceful stop waits for requests that are being answered: for a stream that would be until it is killed. */
    @Test
    void aGatewayThatStopsDoesNotWaitForThem(CapturedOutput log) throws IOException {
        SERVICES.answer(Services.CITY, this::beat);
        var app = new SpringApplicationBuilder(GatewayApplication.class).properties("spring.config.name=gateway").run(
                "--PORT=0", "--MANAGEMENT_PORT=0", "--server.address=127.0.0.1", "--management.server.address=127.0.0.1",
                "--LOG_FORMAT=", "--management.tracing.export.enabled=false", "--DEMO=true",
                "--GATEWAY_TO_RIDE_TOKEN=token-of-ride-service", "--GATEWAY_TO_LOCATION_TOKEN=token-of-location-service",
                "--GATEWAY_TO_CITY_TOKEN=token-of-city-for-tests", "--CITY_URL=" + SERVICES.url(Services.CITY));
        long began;
        try {
            var stream = open(app.getEnvironment().getRequiredProperty("local.server.port", Integer.class), "dee");
            assertThat(stream.body().read()).isPositive();
            began = System.nanoTime();
        } finally {
            app.close();
        }
        assertThat(Duration.ofNanos(System.nanoTime() - began)).isLessThan(Duration.ofSeconds(8));
        assertThat(log.getAll()).as("nobody's fault").doesNotContain("isn't answering", "\tat ");
    }

    private HttpResponse<InputStream> open(int port, String who) {
        try {
            var answer = http.send(ask(port, who), BodyHandlers.ofInputStream());
            open.add(answer.body());
            return answer;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static HttpRequest ask(int port, String who) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + PUSH)).timeout(Duration.ofSeconds(10))
                .header("X-Acting-As", who).header("Accept", "text/event-stream").build();
    }

    private static void say(HttpExchange exchange, String type, LinkedBlockingQueue<String> said) throws IOException {
        exchange.getResponseHeaders().add("Content-Type", type);
        exchange.sendResponseHeaders(200, 0);
        try {
            for (var piece = said.poll(20, TimeUnit.SECONDS); piece != null && !piece.equals(END); piece = said.poll(20, TimeUnit.SECONDS)) {
                exchange.getResponseBody().write(piece.getBytes(UTF_8));
                exchange.getResponseBody().flush();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        exchange.close();
    }

    private static void begin(HttpExchange exchange) throws IOException {
        exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
        exchange.sendResponseHeaders(200, 0);
        exchange.getResponseBody().write(": beat\n\n".getBytes(UTF_8));
        exchange.getResponseBody().flush();
    }

    /** Until the gateway hangs up. */
    private void beat(HttpExchange exchange) throws IOException {
        begin(exchange);
        for (int i = 0; i < 600; i++) {
            pause();
            exchange.getResponseBody().write(": beat\n\n".getBytes(UTF_8));
            exchange.getResponseBody().flush();
        }
    }

    private static void pause() {
        try {
            Thread.sleep(100);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void hold() {
        try {
            release.await(20, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
