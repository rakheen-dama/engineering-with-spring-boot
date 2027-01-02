package com.engineeringwithspringboot.showcase.instagram.gateway;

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
import org.springframework.test.context.TestPropertySource;

/** What is written to the traces, and what isn't. */
@TestPropertySource(properties = "TRACING_SAMPLING=1.0")
class TracesTest extends EdgeTest {

    private static final List<SpanData> FINISHED = new CopyOnWriteArrayList<>();

    @TestConfiguration(proxyBeanMethods = false)
    static class Recording implements SpanProcessor {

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
        SERVICES.answer(Services.POST, HttpExchange::close);              // unreachable: our 502
        assertThat(get("/api/drafts", ANA).statusCode()).isEqualTo(502);
        assertThat(served().getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);

        FINISHED.clear();
        SERVICES.answer(Services.POST, exchange -> Services.json(exchange, 503, "{}"));      // its own 503
        assertThat(get("/api/drafts", ANA).statusCode()).isEqualTo(503);
        assertThat(served().getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);

        FINISHED.clear();
        SERVICES.answer(Services.POST, exchange -> Services.json(exchange, 404, "{}"));
        assertThat(get("/api/drafts", ANA).statusCode()).isEqualTo(404);
        assertThat(served().getStatus().getStatusCode()).isNotEqualTo(StatusCode.ERROR);
    }

    @Test
    void theTraceIsTheOneTheAnswerNamesAndHasNoToken() {
        var answer = get(DRAFT, ANA);

        assertThat(served().getTraceId()).isEqualTo(answer.headers().firstValue("X-Trace-Id").orElseThrow());
        assertThat(FINISHED.toString()).contains("/api/drafts/").doesNotContain("token-");
        assertThat(FINISHED).filteredOn(span -> span.getKind() == SpanKind.SERVER).as("recorded once").hasSize(1);
    }

    @Test
    void whereSomebodyLooksIsNotInTheTrace() {
        assertThat(get(FEED + "?limit=20&cursor=0198a3b2-7c00-7000-8000-00000000cafe", BEN).statusCode()).isEqualTo(200);

        assertThat(served().toString()).contains(FEED);
        assertThat(FINISHED).filteredOn(span -> span.getKind() == SpanKind.CLIENT).hasSize(1)
                .allSatisfy(span -> assertThat(span.getAttributes().toString()).contains(FEED).doesNotContain("cursor", "cafe"));
    }

    /** run.sh, the dashboard and the UI ask every few seconds, and Jaeger keeps the newest traces only. */
    @Test
    void askingForTheSystemsHealthLeavesNoTrace() {
        assertThat(get("/api/system/health", null).statusCode()).isEqualTo(200);
        assertThat(get("/api/drafts", ANA).statusCode()).isEqualTo(200);

        assertThat(served().toString()).contains("/api/drafts");
        assertThat(FINISHED.toString()).doesNotContain("health");
    }

    private static SpanData served() {
        return await().until(() -> FINISHED.stream().filter(span -> span.getKind() == SpanKind.SERVER).findFirst(),
                Optional::isPresent).orElseThrow();
    }
}
