package com.engineeringwithspringboot.showcase.digitalwallet.gateway;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** A service that doesn't answer is named: 502 when it can't be reached or breaks off, 504 when it is too slow. */
@TestPropertySource(properties = {
        "management.tracing.export.enabled=true", "TRACING_SAMPLING=0",   // traces are passed on, none is exported
        "spring.http.clients.read-timeout=1500ms", "gateway.services.notification-service.url=http://127.0.0.1:9"})
class UpstreamErrorsTest extends EdgeTest {

    private final CountDownLatch release = new CountDownLatch(1);

    @AfterEach
    void letGo() {
        release.countDown();
    }

    @Test
    void unreachable() {
        var response = get("/api/notifications", ADA);

        assertRefused(response, 502, "upstream-unavailable");
        assertThat(response.body()).contains("\"service\":\"notification-service\"").doesNotContain("127.0.0.1");
    }

    /** A stalled funding-service costs its own callers the deadline, and the wallet's nothing. */
    @Test
    void noAnswerInTimeWhileTheOthersAnswer() throws Exception {
        var arrived = new CountDownLatch(20);
        SERVICES.answer("funding-service", exchange -> {
            arrived.countDown();
            hold();
        });
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var started = System.nanoTime();
            var stalled = java.util.stream.IntStream.range(0, 20)
                    .mapToObj(i -> threads.submit(() -> send(request("POST", "/api/cash-outs", ADA)))).toList();
            assertThat(arrived.await(10, TimeUnit.SECONDS)).isTrue();

            assertThat(get("/api/wallet", BEN).statusCode()).isEqualTo(200);
            assertThat(stalled).as("the wallet answered while they all waited").noneMatch(java.util.concurrent.Future::isDone);

            for (var one : stalled) {
                var response = one.get(10, TimeUnit.SECONDS);
                assertRefused(response, 504, "upstream-timeout");
                assertThat(response.body()).contains("\"service\":\"funding-service\"");
            }
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isBetween(Duration.ofMillis(1500), Duration.ofSeconds(8));
        } finally {
            release.countDown();
        }
        assertThat(SERVICES.received).as("never retried").hasSize(21);
    }

    /** The deadline is for the whole call: an answer that keeps trickling in is not one. */
    @Test
    void anAnswerThatTrickles() {
        SERVICES.answer("wallet-service", exchange -> {
            begin(exchange, 1000, "{\"half\":");
            while (release.getCount() > 0) {
                exchange.getResponseBody().write(' ');
                exchange.getResponseBody().flush();
                pause();
            }
        });
        var started = System.nanoTime();
        var response = get("/api/wallet", ADA);

        assertRefused(response, 504, "upstream-timeout");
        assertThat(response.body()).contains("\"service\":\"wallet-service\"").doesNotContain("half");
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
    }

    @Test
    void anAnswerThatBreaksOff() {
        SERVICES.answer("wallet-service", exchange -> {
            begin(exchange, 1000, "{\"half\":");
            exchange.close();
        });

        assertRefused(get("/api/wallet", ADA), 502, "upstream-unavailable");
    }

    /** Too late for a 504 once part of it has gone out: the connection breaks, so half an answer can't look whole. */
    @Test
    void aLongAnswerThatStopsHalfwayIsCutOff() {
        SERVICES.answer("wallet-service", exchange -> {
            begin(exchange, 0, "x".repeat(100_000));
            hold();
        });

        assertThatThrownBy(() -> get("/api/movements", ADA)).hasRootCauseInstanceOf(IOException.class);
    }

    @Test
    void docsThatNeverComeAreTheServicesFault() {
        SERVICES.answer("wallet-service", exchange -> {
            begin(exchange, 1000, "{\"openapi\":");
            hold();
        });
        assertRefused(get("/api/docs/wallet-service", null), 504, "upstream-timeout");
    }

    @Test
    void whatAServiceRefusesPassesThroughUnchanged() {
        SERVICES.answer("wallet-service", exchange -> {
            exchange.getResponseHeaders().add("Retry-After", "2");
            Services.json(exchange, 503, "{\"code\":\"busy\"}");
        });
        var response = send(request("POST", "/api/transfers", ADA).header("Idempotency-Key", "k-1"));

        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.body()).isEqualTo("{\"code\":\"busy\"}");
        assertThat(response.headers().firstValue("Retry-After")).hasValue("2");
        assertThat(SERVICES.onlyOne().headers().get("Idempotency-Key")).containsExactly("k-1");
        assertThat(SERVICES.onlyOne().headers().getFirst("traceparent"))
                .contains(response.headers().firstValue("X-Trace-Id").orElseThrow());
    }

    /** Where a service sends somebody is for the client to follow, not for a request that carries our token. */
    @Test
    void aRedirectIsPassedOn() {
        SERVICES.answer("wallet-service", exchange -> {
            exchange.getResponseHeaders().add("Location", SERVICES.url("funding-service") + "/api/top-ups");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });

        assertThat(get("/api/wallet", ADA).statusCode()).isEqualTo(302);
        assertThat(SERVICES.onlyOne().service()).isEqualTo("wallet-service");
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

    private void pause() {
        await(100, TimeUnit.MILLISECONDS);
    }

    private void await(long time, TimeUnit unit) {
        try {
            release.await(time, unit);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
