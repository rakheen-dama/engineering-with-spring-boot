package com.engineeringwithspringboot.showcase.topk.gateway;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * A service that doesn't answer is named: 502 when it can't be reached, breaks off or answers rubbish, 504 when it is too
 * slow. desks is a bare socket here, so that it can say anything.
 */
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = {
        "management.tracing.export.enabled=true", "TRACING_SAMPLING=0",   // traces are passed on, none is exported
        "gateway.services.top-titles.read-timeout=1500ms"})
class UpstreamErrorsTest extends EdgeTest {

    private static final ServerSocket BARE = bare();
    private static volatile String says = "";

    private final CountDownLatch release = new CountDownLatch(1);

    @DynamicPropertySource
    static void bareDesks(DynamicPropertyRegistry registry) {
        registry.add("gateway.services.desks.url", () -> "http://127.0.0.1:" + BARE.getLocalPort());
    }

    /** Whatever {@code says} is, word for word, and then it hangs up. */
    private static ServerSocket bare() {
        try {
            var server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
            Thread.ofVirtual().start(() -> {
                while (!server.isClosed()) {
                    try (var socket = server.accept()) {
                        socket.getInputStream().read(new byte[16_384]);
                        socket.getOutputStream().write(says.getBytes(UTF_8));
                    } catch (IOException e) {
                        // the gateway has hung up first
                    }
                }
            });
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @AfterEach
    void letGo() {
        release.countDown();
    }

    /** It must never look as if the gateway were broken, and what it said is nobody's business. */
    @ParameterizedTest
    @ValueSource(strings = {"", "hello\r\n\r\n", "SSH-2.0-OpenSSH_9.9\r\n", "HTTP/1.1 abc\r\n\r\n", "HTTP/1.1 20\r\n\r\n",
            "HTTP/1.1 200 OK\r\nContent-Length: many\r\n\r\nhello",
            "HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\nhello",
            "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\nhello\r\n",
            "HTTP/1.1 200 OK\r\nContent-Type: not/a/type\r\nContent-Length: 5\r\n\r\nhello"})
    void anAnswerThatIsRubbish(String rubbish) {
        says = rubbish;

        var response = get(DEMO);

        assertRefused(response, 502, "upstream-unavailable");
        assertThat(response.body()).contains("\"service\":\"desks\"").doesNotContain("hello", "OpenSSH", "127.0.0.1");
    }

    /** The deadline, for everybody who waits. That the others are served meanwhile is FrozenServiceTest's. */
    @Test
    void noAnswerInTime() throws Exception {
        var arrived = new CountDownLatch(20);
        SERVICES.answer(Services.TITLES, exchange -> {
            arrived.countDown();
            hold();
        });
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var stalled = IntStream.range(0, 20).mapToObj(i -> threads.submit(() ->
                    send(request("GET", BOARD)))).toList();
            assertThat(arrived.await(10, TimeUnit.SECONDS)).isTrue();

            for (var one : stalled) {
                var response = one.get(10, TimeUnit.SECONDS);
                assertRefused(response, 504, "upstream-timeout");
                assertThat(response.body()).contains("\"service\":\"top-titles\"");
            }
        } finally {
            release.countDown();
        }
        assertThat(SERVICES.received).as("never sent again").hasSize(20);
    }

    @Test
    void anAnswerThatBreaksOff() {
        SERVICES.answer(Services.TITLES, exchange -> {
            begin(exchange, 1000, "{\"half\":");
            exchange.close();
        });

        assertRefused(get(BOARD), 502, "upstream-unavailable");
    }

    /** Too late for a 504 once part of it has gone out: the connection breaks, so half an answer can't look whole. */
    @Test
    void aLongAnswerThatStopsHalfwayIsCutOff() {
        SERVICES.answer(Services.TITLES, exchange -> {
            begin(exchange, 0, "x".repeat(100_000));
            hold();
        });

        assertThatThrownBy(() -> get(BOARD)).hasRootCauseInstanceOf(IOException.class);
    }

    @Test
    void docsThatNeverComeAreTheServicesFault() {
        SERVICES.answer(Services.TITLES, exchange -> {
            begin(exchange, 1000, "{\"openapi\":");
            hold();
        });

        assertRefused(get("/api/docs/top-titles"), 504, "upstream-timeout");
    }

    @Test
    void whatAServiceRefusesPassesThroughUnchanged() {
        SERVICES.answer(Services.TITLES, exchange -> {
            exchange.getResponseHeaders().add("Retry-After", "2");
            Services.answer(exchange, 503, "application/problem+json", "{\"code\":\"figures-unavailable\"}");
        });

        var response = send(request("GET", BOARD));

        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.body()).isEqualTo("{\"code\":\"figures-unavailable\"}");
        assertThat(response.headers().allValues("Retry-After")).containsExactly("2");
        assertThat(response.headers().allValues("Content-Type")).containsExactly("application/problem+json");
        assertThat(SERVICES.onlyOne().headers().getFirst("traceparent"))
                .contains(response.headers().firstValue("X-Trace-Id").orElseThrow());
    }

    /** Where a service sends somebody is for the client to follow, not for a request that carries our token. */
    @Test
    void aRedirectIsPassedOn() {
        SERVICES.answer(Services.TITLES, exchange -> {
            exchange.getResponseHeaders().add("Location", SERVICES.url(Services.DESKS) + BOARD);
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });

        assertThat(get(BOARD).statusCode()).isEqualTo(302);
        assertThat(SERVICES.onlyOne().service()).isEqualTo(Services.TITLES);
    }

    /** One line that says who and why, and nothing that opens a door. */
    @Test
    void theLogNamesTheServiceAndNoSecret(CapturedOutput log) {
        assertThat(get(BOARD).statusCode()).isEqualTo(200);       // whatever the test before this one left
        SERVICES.answer(Services.TITLES, HttpExchange::close);

        assertThat(get(BOARD + "?limit=opaque").statusCode()).isEqualTo(502);

        assertThat(about(log, "WARN")).singleElement().asString().contains("top-titles:board", "502").doesNotContain("/v1/");
        assertThat(log.getAll()).doesNotContain("token-", "opaque", "\tat ");
    }

    /** However many ask meanwhile: one line when it goes, one when it is back. */
    @Test
    void anOutageIsTwoLinesInTheLog(CapturedOutput log) {
        assertThat(get(BOARD).statusCode()).isEqualTo(200);
        int before = log.getAll().length();
        for (int outage = 1; outage <= 2; outage++) {
            SERVICES.answer(Services.TITLES, HttpExchange::close);
            for (int i = 0; i < 5; i++) {
                assertRefused(get(BOARD), 502, "upstream-unavailable");
            }
            SERVICES.reset();
            assertThat(get(BOARD).statusCode()).isEqualTo(200);
            assertThat(get(BOARD).statusCode()).isEqualTo(200);
        }

        assertThat(log.getAll().substring(before).lines().filter(line -> line.contains("top-titles"))
                .map(line -> line.contains("WARN") ? "gone" : line.contains("top-titles is back") ? "back" : line))
                .containsExactly("gone", "back", "gone", "back");
    }

    /** Requests that the service left hanging while it was away end long after it is back. That isn't another outage. */
    @Test
    void whatTimesOutAfterTheServiceIsBackIsTheOldOutage(CapturedOutput log) throws Exception {
        assertThat(get(BOARD).statusCode()).isEqualTo(200);
        int before = log.getAll().length();
        var hanging = new CountDownLatch(3);
        SERVICES.answer(Services.TITLES, exchange -> {
            if (exchange.getRequestURI().toString().contains("limit=3")) {
                hanging.countDown();
                hold();
            }
            exchange.close();
        });
        try (var callers = Executors.newVirtualThreadPerTaskExecutor()) {
            var left = IntStream.range(0, 3).mapToObj(i -> callers.submit(() -> get(BOARD + "?limit=3").statusCode())).toList();
            assertThat(hanging.await(1, TimeUnit.SECONDS)).isTrue();
            assertRefused(get(BOARD), 502, "upstream-unavailable");
            SERVICES.reset();
            assertThat(get(BOARD).statusCode()).as("back").isEqualTo(200);
            for (var one : left) {
                assertThat(one.get(10, TimeUnit.SECONDS)).isEqualTo(504);
                assertThat(get(BOARD).statusCode()).isEqualTo(200);
            }
        }

        assertThat(log.getAll().substring(before).lines().filter(line -> line.contains("top-titles"))
                .map(line -> line.contains("WARN") ? "gone" : line.contains("top-titles is back") ? "back" : line))
                .containsExactly("gone", "back");
    }

    private static List<String> about(CapturedOutput log, String level) {
        return log.getAll().lines().filter(line -> line.contains(level) && line.contains("top-titles")).toList();
    }

    private static void begin(HttpExchange exchange, long length, String start) throws IOException {
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, length);
        exchange.getResponseBody().write(start.getBytes(UTF_8));
        exchange.getResponseBody().flush();
    }

    private void hold() {
        await(20, TimeUnit.SECONDS);
    }

    private void await(long time, TimeUnit unit) {
        try {
            release.await(time, unit);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
