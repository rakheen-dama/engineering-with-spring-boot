package com.engineeringwithspringboot.showcase.digitalwallet.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.WalletTest;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.trace.ReadWriteSpan;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.SpanProcessor;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.RestClient;

/**
 * Whether a request is traced is its caller's decision, whatever share this service samples itself (here: all). The
 * crowd counts on it: it asks for 1% of its payments to be traced.
 */
@TestPropertySource(properties = {"TRACING_SAMPLING=1.0",
        "management.tracing.export.enabled=true",                     // off, Boot propagates nothing
        "OTLP_TRACES_ENDPOINT=http://127.0.0.1:9/v1/traces"})
class TraceSamplingTest extends WalletTest {

    private static final String LEFT_OUT = "0af7651916cd43dd8448eb211c80319c";
    private static final String CHOSEN = "1af7651916cd43dd8448eb211c80319c";
    private static final Set<String> TRACED = ConcurrentHashMap.newKeySet();

    @LocalServerPort
    int port;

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
            if (span.getSpanContext().isSampled()) {
                TRACED.add(span.getSpanContext().getTraceId());
            }
        }

        @Override
        public boolean isEndRequired() {
            return true;
        }
    }

    @Test
    void theCallersDecisionIsFollowed() {
        call("00-" + LEFT_OUT + "-b7ad6b7169203331-00");
        call("00-" + CHOSEN + "-b7ad6b7169203331-01");

        await().until(() -> TRACED.contains(CHOSEN));
        assertThat(TRACED).doesNotContain(LEFT_OUT);
    }

    private void call(String traceparent) {
        RestClient.create("http://127.0.0.1:" + port).get().uri("/v3/api-docs")
                .header("X-Caller-Token", GATEWAY).header("traceparent", traceparent).retrieve().toBodilessEntity();
    }
}
