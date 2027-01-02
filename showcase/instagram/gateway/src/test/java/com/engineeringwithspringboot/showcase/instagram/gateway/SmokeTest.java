package com.engineeringwithspringboot.showcase.instagram.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

/** The edge on its own: ready, the UI from its jar, the actuator not on the public port. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=gateway", "management.server.port=0", "server.address=127.0.0.1", "management.server.address=127.0.0.1",
        "management.tracing.export.enabled=false",
        "LOG_FORMAT=", "GATEWAY_TO_POST_TOKEN=token-of-post-service", "GATEWAY_TO_FOLLOW_TOKEN=token-of-follow-service",
        "GATEWAY_TO_FEED_TOKEN=token-of-feed-service", "GATEWAY_TO_PROCESSING_TOKEN=token-of-processing-service"})
class SmokeTest {

    @LocalServerPort
    int port;

    @LocalManagementPort
    int managementPort;

    @Test
    void startsReadyAndServesTheUi() {
        assertThat(get(managementPort, "/actuator/health/readiness").getBody()).contains("\"status\":\"UP\"");
        assertThat(get(port, "/actuator/health").getStatusCode().value())
                .as("the actuator is on its own port only").isEqualTo(404);

        for (var path : new String[] {"/", "/drafts"}) {
            var page = get(port, path);
            assertThat(page.getBody()).as(path).contains("<div id=\"root\">");
            assertThat(page.getHeaders().getFirst("Content-Security-Policy")).contains("script-src 'self' 'sha256-")
                    .contains("frame-ancestors 'none'")
                    .contains("connect-src 'self' http://localhost:31123 http://localhost:31140;");
        }

        var meta = get(port, "/api/meta");
        assertThat(meta.getBody()).contains("\"app\":\"instagram\"").contains("\"demo\":false,\"people\":[]");
        assertThat(meta.getHeaders().getFirst("X-Trace-Id")).matches("[0-9a-f]{32}");
        assertThat(get(port, "/api/no-such-thing").getBody()).contains("\"code\":\"not-found\"");
    }

    private static ResponseEntity<String> get(int port, String path) {
        return RestClient.create("http://127.0.0.1:" + port).get().uri(path)
                .retrieve().onStatus(s -> true, (request, response) -> { }).toEntity(String.class);
    }
}
