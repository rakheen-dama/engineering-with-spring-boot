package com.engineeringwithspringboot.showcase.uber.matching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.uber.matching.support.Kafka;
import com.engineeringwithspringboot.showcase.uber.matching.support.PushStub.Phone;
import com.engineeringwithspringboot.showcase.uber.matching.support.World;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SpanProcessor;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** One trace per ride: from the event that began it to the push, through Temporal. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=matching-service", "management.server.port=0", "LOG_FORMAT=", "TRACING_SAMPLING=1.0",
        "management.tracing.export.otlp.enabled=false"})
@AutoConfigureTracing
@DirtiesContext
class TraceTest {

    private static final String RIDERS = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final World WORLD = new World();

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
    static void world(DynamicPropertyRegistry registry) {
        WORLD.settings().forEach((name, value) -> registry.add(name, () -> value));
    }

    @AfterAll
    static void close() {
        WORLD.close();
    }

    @Autowired
    InMemorySpanExporter spans;

    @Test
    void oneTracePerRide() {
        int area = World.area();
        WORLD.driver("dee", area, 100, Phone.ACCEPT);
        var ride = UUID.randomUUID();
        var matchBy = Instant.now().plusSeconds(60);
        WORLD.rides.requested(ride, matchBy);
        Kafka.shared().send(WORLD.settings().get("matching.topics.requests"), ride.toString(),
                "{\"rideId\":\"%s\",\"lat\":%d,\"lng\":28.0473,\"matchBy\":\"%s\"}".formatted(ride, area, matchBy),
                new RecordHeader("traceparent", ("00-" + RIDERS + "-00f067aa0ba902b7-01").getBytes(StandardCharsets.UTF_8)));
        WORLD.awaitStatus(ride, "MATCHED", 20);
        await().atMost(Duration.ofSeconds(10)).until(() -> spans.getFinishedSpanItems().stream().anyMatch(s -> s.getName().equals("RunActivity:Offer")));

        assertThat(WORLD.rides.calls()).filteredOn(c -> c.method().equals("PUT")).isNotEmpty()
                .allSatisfy(call -> assertThat(call.traceparent()).contains(RIDERS));
        assertThat(WORLD.push.calls()).isNotEmpty().allSatisfy(call -> assertThat(call.traceparent()).contains(RIDERS));
        assertThat(WORLD.location.calls()).isNotEmpty().allSatisfy(call -> assertThat(call.traceparent()).contains(RIDERS));
        assertThat(spans.getFinishedSpanItems()).extracting(SpanData::getName).contains("StartWorkflow:MatchWorkflow", "RunActivity:Offer");
        assertThat(spans.getFinishedSpanItems()).extracting(s -> s.getAttributes().toString()).noneMatch(a -> a.contains("test-token"));
        assertThat(spans.getFinishedSpanItems()).extracting(s -> s.getAttributes().toString()).as("where the rider is")
                .anyMatch(a -> a.contains("/internal/drivers/nearby")).noneMatch(a -> a.contains("28.0473"));
    }
}
