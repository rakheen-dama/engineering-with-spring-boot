package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.sun.net.httpserver.HttpExchange;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.trace.ReadWriteSpan;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.SpanProcessor;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.TestPropertySource;

/** What is written to the traces, and what isn't. */
@TestPropertySource(properties = "TRACING_SAMPLING=1.0")
class TracesTest extends EdgeTest {

    private static final List<SpanData> FINISHED = new CopyOnWriteArrayList<>();

    @Autowired
    private HealthEndpoint health;

    @TestConfiguration(proxyBeanMethods = false)
    static class Recording implements SpanProcessor {

        @Bean
        static SpanProcessor recordingSpanProcessor() {
            return new Recording();
        }

        @Override
        public void onStart(Context parent, ReadWriteSpan span) {
        }

        @Override
        public boolean isStartRequired() {
            return false;
        }

        @Override
        public void onEnd(ReadableSpan span) {
            FINISHED.add(span.toSpanData());
        }

        @Override
        public boolean isEndRequired() {
            return true;
        }
    }

    @BeforeEach
    void forget() {
        FINISHED.clear();
    }

    @Test
    void aServerErrorIsAnErrorInTheTraceWhoeverMadeIt() {
        SERVICES.answer("payment-service", HttpExchange::close);              // unreachable: our 502
        assertThat(send(Signed.get("/v1/payment-intents/pi_a")).statusCode()).isEqualTo(502);
        assertThat(served().getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);

        FINISHED.clear();
        SERVICES.answer("payment-service", exchange -> Services.json(exchange, 503, "{}"));      // its own 503
        assertThat(send(Signed.get("/v1/payment-intents/pi_a")).statusCode()).isEqualTo(503);
        assertThat(served().getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);

        FINISHED.clear();
        SERVICES.answer("payment-service", exchange -> Services.json(exchange, 404, "{}"));
        assertThat(send(Signed.get("/v1/payment-intents/pi_a")).statusCode()).isEqualTo(404);
        assertThat(served().getStatus().getStatusCode()).isNotEqualTo(StatusCode.ERROR);
    }

    @Test
    void aCardNumberInAnAddressIsNotWrittenDown() {
        assertThat(send(Signed.get("/v1/payment-intents/4242424242424242")).statusCode()).isEqualTo(400);

        assertThat(served().toString()).contains("/v1/payment-intents/[card number]").doesNotContain("4242424242424242");
    }

    @Test
    void theReadinessProbeLeavesNoTrace() {
        assertThat(health.healthForPath("readiness")).isNotNull();
        redis.hasKey("something");

        await().until(() -> FINISHED.stream().anyMatch(span -> span.getName().equalsIgnoreCase("exists")));
        assertThat(FINISHED).extracting(SpanData::getName).noneMatch(name -> name.equalsIgnoreCase("info"));
    }

    private static SpanData served() {
        return await().until(() -> FINISHED.stream().filter(span -> span.getKind() == SpanKind.SERVER).findFirst(),
                java.util.Optional::isPresent).orElseThrow();
    }
}
