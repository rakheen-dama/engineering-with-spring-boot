package com.engineeringwithspringboot.showcase.strava.leaderboard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.strava.leaderboard.support.BoardTest;
import com.engineeringwithspringboot.showcase.strava.leaderboard.support.Redis;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.data.StatusData;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/** The event goes on in the trace of the request that saved the activity; a 503 is a failed span; jobs leave no traces. */
@DirtiesContext
@TestPropertySource(properties = {"TRACING_SAMPLING=1.0", "management.tracing.export.enabled=true",
        "management.tracing.export.otlp.enabled=false"})
class TracesTest extends BoardTest {

    private static final Redis REDIS = Redis.notStarted();
    private static final List<SpanData> SPANS = new CopyOnWriteArrayList<>();

    @TestConfiguration
    static class Collected {
        @Bean
        SpanExporter collect() {
            return new SpanExporter() {
                @Override
                public CompletableResultCode export(Collection<SpanData> spans) {
                    SPANS.addAll(spans);
                    return CompletableResultCode.ofSuccess();
                }

                @Override
                public CompletableResultCode flush() {
                    return CompletableResultCode.ofSuccess();
                }

                @Override
                public CompletableResultCode shutdown() {
                    return CompletableResultCode.ofSuccess();
                }
            };
        }
    }

    @DynamicPropertySource
    static void own(DynamicPropertyRegistry registry) {
        REDIS.start();
        own(registry, REDIS::port);
    }

    @AfterAll
    static void stop() {
        REDIS.stop();
    }

    @Override
    protected Redis redis() {
        return REDIS;
    }

    @Test
    void whatSomebodyAskedFor() {
        awaitBuilt();
        var trace = "0af7651916cd43dd8448eb211c80319c";
        send(activity("ada", "GB", "RUN", 0, 500), new RecordHeader("traceparent",
                ("00-" + trace + "-b7ad6b7169203331-01").getBytes(StandardCharsets.UTF_8)));
        awaitApplied();
        REDIS.commands().del("board:built");
        isProblem(board("ada", "RUN", "GB", "all-time", 10), 503, "being-rebuilt");
        await().atMost(Duration.ofSeconds(30)).until(() -> SPANS.stream().anyMatch(s -> s.getTraceId().equals(trace))
                && SPANS.stream().anyMatch(s -> s.getStatus().getStatusCode() == StatusData.error().getStatusCode()));
        assertThat(SPANS).extracting(SpanData::getName).noneMatch(name -> name.contains("actuator") || name.startsWith("task"));
    }
}
