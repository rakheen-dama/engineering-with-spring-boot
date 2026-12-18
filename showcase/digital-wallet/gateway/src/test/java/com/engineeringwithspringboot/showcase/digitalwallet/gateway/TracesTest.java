package com.engineeringwithspringboot.showcase.digitalwallet.gateway;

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
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.TestPropertySource;

/** What is written to the traces, and what isn't. */
@TestPropertySource(properties = "TRACING_SAMPLING=1.0")
class TracesTest extends EdgeTest {

    private static final List<SpanData> FINISHED = new CopyOnWriteArrayList<>();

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
        SERVICES.answer("wallet-service", HttpExchange::close);              // unreachable: our 502
        assertThat(get("/api/wallet", ADA).statusCode()).isEqualTo(502);
        assertThat(served().getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);

        FINISHED.clear();
        SERVICES.answer("wallet-service", exchange -> Services.json(exchange, 503, "{}"));      // its own 503
        assertThat(get("/api/wallet", ADA).statusCode()).isEqualTo(503);
        assertThat(served().getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);

        FINISHED.clear();
        SERVICES.answer("wallet-service", exchange -> Services.json(exchange, 404, "{}"));
        assertThat(get("/api/wallet", ADA).statusCode()).isEqualTo(404);
        assertThat(served().getStatus().getStatusCode()).isNotEqualTo(StatusCode.ERROR);
    }

    /** A user id opens an account, and whoever may read traces shouldn't have it. Nor our tokens. */
    @Test
    void nobodysIdAndNoTokenIsWrittenDown() {
        assertThat(get("/api/wallet", ADA).statusCode()).isEqualTo(200);

        served();
        assertThat(FINISHED.toString()).contains("/api/wallet").doesNotContain(ADA, "token-");
    }

    /** run.sh, the dashboard and the UI ask every few seconds, and Jaeger keeps the newest traces only. */
    @Test
    void askingForTheSystemsHealthLeavesNoTrace() {
        assertThat(get("/api/system/health", null).statusCode()).isEqualTo(200);
        assertThat(get("/api/wallet", ADA).statusCode()).isEqualTo(200);

        assertThat(served().toString()).contains("/api/wallet");
        assertThat(FINISHED.toString()).doesNotContain("health");
    }

    private static SpanData served() {
        return await().until(() -> FINISHED.stream().filter(span -> span.getKind() == SpanKind.SERVER).findFirst(),
                Optional::isPresent).orElseThrow();
    }
}
