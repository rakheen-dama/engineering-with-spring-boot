package com.engineeringwithspringboot.showcase.scalingreads.app.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.scalingreads.app.Instance;
import com.engineeringwithspringboot.showcase.scalingreads.app.Stores;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;

/** Jaeger gets what somebody asked for, and not what the app asks Redis by itself: once a second while Redis is away. */
class ObservationsTest {

    private static final List<SpanData> SPANS = new CopyOnWriteArrayList<>();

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

    @Test
    void askingWhetherRedisIsBackLeavesNoTrace() throws Exception {
        var traced = Map.<String, Object>of("TRACING_SAMPLING", "1.0", "management.tracing.export.enabled", true,
                "management.tracing.export.otlp.enabled", false);
        // A start is such a moment too: the gate is closed until Redis has answered.
        try (var app = Instance.start(Stores.shared(), "app-1", traced, Collected.class)) {
            assertThat(new Http(app).get("/api/products/" + app.shop().product("10.00")).status()).isEqualTo(200);
            app.context.getBean(SdkTracerProvider.class).forceFlush().join(10, TimeUnit.SECONDS);
        }
        var toStores = SPANS.stream().filter(s -> s.getKind() == SpanKind.CLIENT).toList();
        assertThat(toStores).filteredOn(s -> s.getParentSpanContext().isValid()).as("a request's own").isNotEmpty();
        assertThat(toStores).filteredOn(s -> !s.getParentSpanContext().isValid()).extracting(SpanData::getName)
                .as("nobody's").isEmpty();
    }
}
