package com.engineeringwithspringboot.showcase.youtube.processing;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.youtube.processing.support.Films;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;

/** The service starts without anything around it, and answers known callers on their own paths only. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=processing-service", "management.server.port=0", "management.tracing.export.enabled=false",
        "LOG_FORMAT=", "PROCESSING_STORAGE_SECRET=test-storage-secret", "PROCESSING_TO_VIDEO_TOKEN=test-token-to-video",
        "GATEWAY_TO_PROCESSING_TOKEN=" + SmokeTest.GATEWAY, "STORAGE_EVENTS_TOKEN=storage-token-0123456",
        "TEMPORAL_ADDRESS=127.0.0.1:1", "VIDEO_URL=http://127.0.0.1:1", "PRLIMIT=", "CHOOM=", "WORK_DIR=build/work-smoke"})
class SmokeTest {

    static final String GATEWAY = "test-token-gateway-to-processing";

    @DynamicPropertySource
    static void ffmpeg(DynamicPropertyRegistry registry) {
        registry.add("FFMPEG", () -> Films.tool("ffmpeg"));
        registry.add("FFPROBE", () -> Films.tool("ffprobe"));
    }

    @LocalServerPort
    int port;

    @LocalManagementPort
    int managementPort;

    @Test
    void startsWithoutTemporalAndAnswersKnownCallersOnly() {
        assertThat(get(managementPort, "/actuator/health/liveness", null).getBody()).contains("\"status\":\"UP\"");
        assertThat(get(managementPort, "/actuator/health/readiness", null).getStatusCode().value())
                .as("it can't do its job").isEqualTo(503);
        assertThat(get(port, "/actuator/health", GATEWAY).getStatusCode().value())
                .as("the actuator is on its own port only").isEqualTo(403);

        var stranger = get(port, "/api/clips/x/steps", null);
        assertThat(stranger.getStatusCode().value()).isEqualTo(401);
        assertThat(stranger.getHeaders().getContentType()).hasToString("application/problem+json;charset=UTF-8");
        assertThat(stranger.getBody()).contains("\"code\":\"caller-unknown\"");

        assertThat(get(port, "/storage-events", GATEWAY).getBody()).contains("\"code\":\"caller-not-allowed\"");
        assertThat(get(port, "/api/clips/x/steps", "storage-token-0123456").getBody())
                .contains("\"code\":\"caller-not-allowed\"");
        assertThat(get(port, "/v3/api-docs", GATEWAY).getBody()).contains("\"openapi\"").doesNotContain("/storage-events");
        assertThat(get(port, "/api/no-such-thing", GATEWAY).getBody()).contains("\"code\":\"not-found\"");
        assertThat(asStorage(port, "storage-token-0123456")).as("past the token check: an empty event").isEqualTo(204);
        assertThat(asStorage(port, "another-token-0123456")).isEqualTo(401);
    }

    private static ResponseEntity<String> get(int port, String path, String token) {
        return RestClient.create("http://127.0.0.1:" + port).get().uri(path)
                .headers(h -> {
                    if (token != null) {
                        h.set("X-Caller-Token", token);
                    }
                })
                .retrieve().onStatus(s -> true, (request, response) -> { }).toEntity(String.class);
    }

    /** Storage sends its token the only way it can. */
    private static int asStorage(int port, String token) {
        return RestClient.create("http://127.0.0.1:" + port).post().uri("/storage-events")
                .header("Authorization", "Bearer " + token)
                .retrieve().onStatus(s -> true, (request, response) -> { }).toBodilessEntity().getStatusCode().value();
    }
}
