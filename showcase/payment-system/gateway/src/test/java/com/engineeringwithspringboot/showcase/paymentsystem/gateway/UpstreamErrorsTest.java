package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** A service that doesn't answer is named: 502 when it can't be reached or breaks off, 504 when it is too slow. */
@TestPropertySource(properties = {
        "management.tracing.export.enabled=true", "TRACING_SAMPLING=0",   // traces are passed on, none is exported
        "spring.http.clients.read-timeout=1s", "gateway.services.card-vault.url=http://127.0.0.1:9"})
class UpstreamErrorsTest extends EdgeTest {

    private final CountDownLatch release = new CountDownLatch(1);

    @AfterEach
    void letGo() {
        release.countDown();
    }

    @Test
    void unreachable() {
        var response = new Browser(port).get("/v1/elements/key");

        assertRefused(response, 502, "upstream-unavailable");
        assertThat(response.body()).contains("\"service\":\"card-vault\"");
    }

    @Test
    void noAnswerInTime() {
        SERVICES.answer("payment-service", exchange -> hold());
        var started = System.nanoTime();
        var response = send(Signed.charge("k"));

        assertRefused(response, 504, "upstream-timeout");
        assertThat(response.body()).contains("\"service\":\"payment-service\"");
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
        assertThat(SERVICES.received).as("never retried").hasSize(1);
    }

    /** The deadline is for the whole call: headers and half a body in time are not an answer. */
    @Test
    void anAnswerThatStopsHalfway() {
        SERVICES.answer("reconciliation-service", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, 1000);
            exchange.getResponseBody().write("{\"half\":".getBytes(UTF_8));
            exchange.getResponseBody().flush();
            hold();
        });
        var response = send(Signed.get("/v1/balance"));

        assertRefused(response, 504, "upstream-timeout");
        assertThat(response.body()).contains("\"service\":\"reconciliation-service\"").doesNotContain("half");
    }

    @Test
    void anAnswerThatBreaksOff() {
        SERVICES.answer("reconciliation-service", exchange -> {
            exchange.sendResponseHeaders(200, 1000);
            exchange.getResponseBody().write("{\"half\":".getBytes(UTF_8));
            exchange.getResponseBody().flush();
            exchange.close();
        });
        var response = send(Signed.get("/v1/balance"));

        assertRefused(response, 502, "upstream-unavailable");
    }

    /** Too late for a 504 once part of it has gone out: the connection breaks, so half an answer can't look whole. */
    @Test
    void aLongAnswerThatStopsHalfwayIsCutOff() {
        SERVICES.answer("reconciliation-service", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write(new byte[100_000]);
            exchange.getResponseBody().flush();
            hold();
        });

        assertThatThrownBy(() -> send(Signed.get("/v1/balance"))).hasRootCauseInstanceOf(java.io.IOException.class);
    }

    @Test
    void whatAServiceRefusesPassesThroughUnchanged() {
        SERVICES.answer("payment-service", exchange -> {
            exchange.getResponseHeaders().add("Retry-After", "2");
            Services.json(exchange, 503, "{\"code\":\"busy\"}");
        });
        var response = send(Signed.charge("k"));

        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.body()).isEqualTo("{\"code\":\"busy\"}");
        assertThat(response.headers().firstValue("Retry-After")).hasValue("2");
        assertThat(SERVICES.onlyOne().headers().getFirst("traceparent"))
                .contains(response.headers().firstValue("X-Trace-Id").orElseThrow());
    }

    @Test
    void paymentServiceDownMeansNobodyKnowsWhoIsCalling() {
        SERVICES.merchants.put("pk_test_broken", new Services.Merchant("", "pk_test_broken", ""));
        assertRefused(send(Signed.request(new Services.Merchant("m", "pk_test_broken", "s"), "GET", "/v1/balance", null,
                "")), 503, "auth-unavailable");
        assertThat(SERVICES.keyLookups).hasSize(2);
        assertThat(SERVICES.received).isEmpty();
    }

    private void hold() {
        try {
            release.await(20, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
