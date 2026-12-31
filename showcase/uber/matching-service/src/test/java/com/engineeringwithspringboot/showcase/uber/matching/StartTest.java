package com.engineeringwithspringboot.showcase.uber.matching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.uber.matching.support.Kafka;
import com.engineeringwithspringboot.showcase.uber.matching.support.Temporal;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** It starts with neither Temporal nor Kafka there, stays alive, and is ready while Temporal is. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=matching-service", "management.server.port=0", "management.tracing.export.enabled=false", "LOG_FORMAT=",
        "MATCHING_TO_RIDE_TOKEN=test-token-matching-to-ride", "MATCHING_TO_LOCATION_TOKEN=test-token-matching-to-location",
        "MATCHING_TO_CITY_TOKEN=test-token-matching-to-city"})
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext
class StartTest {

    private static final Temporal TEMPORAL = Temporal.notStarted();
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @LocalServerPort
    int port;
    @LocalManagementPort
    int managementPort;

    @DynamicPropertySource
    static void own(DynamicPropertyRegistry registry) {
        registry.add("TEMPORAL_ADDRESS", TEMPORAL::address);
        registry.add("KAFKA_BOOTSTRAP_SERVERS", () -> Kafka.notStarted().address());
    }

    @AfterAll
    static void stop() {
        TEMPORAL.stop();
    }

    @Test
    void beforeTemporal(CapturedOutput output) {
        assertThat(status(managementPort, "/actuator/health/liveness")).isEqualTo(200);
        assertThat(status(managementPort, "/actuator/health/readiness")).isEqualTo(503);

        TEMPORAL.start();
        await().atMost(Duration.ofSeconds(15)).until(this::ready);

        TEMPORAL.kill();
        await().atMost(Duration.ofSeconds(15)).until(() -> !ready());
        assertThat(status(managementPort, "/actuator/health/liveness")).isEqualTo(200);
        TEMPORAL.startAgain();
        await().atMost(Duration.ofSeconds(60)).until(this::ready);
        assertThat(output.getAll().split("Temporal isn't answering", -1)).as("once before it came, once when it was killed").hasSize(3);
    }

    /** Nobody calls it: its first port has nothing. */
    @Test
    void itHasNoApi() {
        for (var path : new String[] {"/", "/api", "/v3/api-docs", "/swagger-ui.html", "/actuator/health", "/internal"}) {
            assertThat(status(port, path)).as(path).isEqualTo(404);
        }
    }

    private boolean ready() {
        return status(managementPort, "/actuator/health/readiness") == 200;
    }

    private static int status(int port, String path) {
        try {
            return HTTP.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(10)).build(),
                    BodyHandlers.discarding()).statusCode();
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
