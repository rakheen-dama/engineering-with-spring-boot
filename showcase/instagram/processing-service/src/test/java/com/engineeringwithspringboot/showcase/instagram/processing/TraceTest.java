package com.engineeringwithspringboot.showcase.instagram.processing;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.instagram.processing.support.Compose;
import com.engineeringwithspringboot.showcase.instagram.processing.support.FakePostService;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Films;
import com.engineeringwithspringboot.showcase.instagram.processing.support.ImageTools;
import com.engineeringwithspringboot.showcase.instagram.processing.support.Infra;
import com.engineeringwithspringboot.showcase.instagram.processing.support.StorageEvent;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SpanProcessor;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;

/** One trace per draft, from storage's event to post-service; none from who only asks how far it is. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=processing-service", "management.server.port=0", "server.address=127.0.0.1", "management.server.address=127.0.0.1", "LOG_FORMAT=",
        "TRACING_SAMPLING=1.0", "TEMPORAL_NAMESPACE=" + Infra.TRACES, "processing.ask-every=1s",
        "management.tracing.export.otlp.enabled=false"})
@AutoConfigureTracing
@DirtiesContext
class TraceTest {

    private static final String CALLER = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final FakePostService POST = new FakePostService(Compose.secret("PROCESSING_TO_POST_TOKEN"));

    @TestConfiguration
    static class Spans {

        @Bean
        InMemorySpanExporter spans() {
            return InMemorySpanExporter.create();
        }

        @Bean
        SpanProcessor keep(InMemorySpanExporter spans) {
            return SimpleSpanProcessor.create(spans);
        }
    }

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) {
        Map.of("TEMPORAL_ADDRESS", Infra.temporalAddress(), "STORAGE_URL", "http://127.0.0.1:" + Infra.storagePort(),
                "POST_URL", "http://127.0.0.1:" + POST.port(),
                "PROCESSING_STORAGE_SECRET", Compose.secret("PROCESSING_STORAGE_SECRET"),
                "PROCESSING_TO_POST_TOKEN", Compose.secret("PROCESSING_TO_POST_TOKEN"),
                "GATEWAY_TO_PROCESSING_TOKEN", Compose.secret("GATEWAY_TO_PROCESSING_TOKEN"),
                "STORAGE_EVENTS_TOKEN", Compose.secret("STORAGE_EVENTS_TOKEN"), "WORK_DIR", ImageTools.BUILD.resolve("work-trace").toString(),
                "CHOOM", ImageTools.settings(null).choom())
                .forEach((name, value) -> registry.add(name, () -> value));
        registry.add("FFMPEG", () -> "/usr/bin/ffmpeg");
        registry.add("FFPROBE", () -> "/usr/bin/ffprobe");
        registry.add("PRLIMIT", () -> "/usr/bin/prlimit");
    }

    @Autowired
    InMemorySpanExporter spans;

    @LocalServerPort
    int port;

    @LocalManagementPort
    int managementPort;

    @Test
    void oneTracePerDraftAndNoneForLooking() {
        var id = UUID.randomUUID();
        POST.upload(id, "video");
        try (var uploads = Infra.storageAs("post-service", "POST_STORAGE_SECRET")) {
            uploads.putObject(b -> b.bucket("halfstop").key("uploads/" + id), Films.film("640x360", 2));
        }
        var http = RestClient.create("http://127.0.0.1:" + port);
        http.post().uri("/storage-events").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + Compose.secret("STORAGE_EVENTS_TOKEN"))
                .header("traceparent", "00-" + CALLER + "-00f067aa0ba902b7-01")
                .body(StorageEvent.of(id, Instant.now())).retrieve().toBodilessEntity();
        Awaitility.await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(200)).ignoreExceptions().until(() -> {
            http.get().uri("/api/drafts/{id}/steps", id).header("X-User-Id", "ben")
                    .header("X-Caller-Token", Compose.secret("GATEWAY_TO_PROCESSING_TOKEN"))
                    .header("traceparent", "00-" + CALLER.replace('4', '5') + "-00f067aa0ba902b7-00")      // not sampled
                    .retrieve().toBodilessEntity();
            RestClient.create("http://127.0.0.1:" + managementPort).get().uri("/actuator/health/readiness").retrieve()
                    .toBodilessEntity();
            return spans.getFinishedSpanItems().stream().anyMatch(s -> s.getName().equals("RunActivity:RemoveWork"));
        });

        var all = spans.getFinishedSpanItems();
        assertThat(all).extracting(SpanData::getTraceId).as("%s", all.stream().map(SpanData::getName).toList())
                .containsOnly(CALLER);
        assertThat(all).extracting(SpanData::getName).contains("StartWorkflow:PrepareMedia", "RunActivity:Check",
                "RunActivity:Cut", "RunActivity:Transcode", "RunActivity:Stills", "RunActivity:Ready")
                .anyMatch(n -> n.contains("put")).noneMatch(n -> n.contains("Query"));
        assertThat(all).extracting(s -> s.getAttributes().toString()).noneMatch(a -> a.contains("test-"));
    }
}
