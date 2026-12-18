package com.engineeringwithspringboot.showcase.youtube.video;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.youtube.video.support.VideoTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

/** The service starts against its own database, is ready without Redis and storage, and answers known callers on their own paths only. */
class SmokeTest extends VideoTest {

    @LocalServerPort
    int port;

    @LocalManagementPort
    int managementPort;

    @Test
    void startsReadyAndAnswersKnownCallersOnly() {
        assertThat(get(managementPort, "/actuator/health/readiness", null).getBody()).contains("\"status\":\"UP\"");
        assertThat(get(port, "/actuator/health", GATEWAY).getStatusCode().value())
                .as("the actuator is on its own port only").isEqualTo(403);

        var stranger = get(port, "/api/shelf", null);
        assertThat(stranger.getStatusCode().value()).isEqualTo(401);
        assertThat(stranger.getHeaders().getContentType()).hasToString("application/problem+json;charset=UTF-8");
        assertThat(stranger.getBody()).contains("\"code\":\"caller-unknown\"");

        assertThat(get(port, "/internal/clips/waiting", GATEWAY).getBody()).contains("\"code\":\"caller-not-allowed\"");
        assertThat(get(port, "/api/shelf", PROCESSING).getBody()).contains("\"code\":\"caller-not-allowed\"");
        assertThat(get(port, "/v3/api-docs", GATEWAY).getBody()).contains("\"openapi\"").doesNotContain("/internal/");
        assertThat(get(port, "/api/no-such-thing", GATEWAY).getBody()).contains("\"code\":\"not-found\"");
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
}
