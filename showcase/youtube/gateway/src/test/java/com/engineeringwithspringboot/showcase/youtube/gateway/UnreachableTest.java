package com.engineeringwithspringboot.showcase.youtube.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** One service has no process behind its address, the other not even an address: 502 for each, and the rest goes on. */
@TestPropertySource(properties = {
        "gateway.services.processing-service.url=http://127.0.0.1:9", "gateway.services.processing-service.health-url=http://127.0.0.1:9",
        "gateway.services.video-service.url=http://video-service.invalid:31101",
        "gateway.services.video-service.health-url=http://video-service.invalid:31151"})
class UnreachableTest extends EdgeTest {

    @Test
    void eachIsNamedAndNothingAboutWhereItIs() {
        for (var path : new String[] {"/api/clips/" + CLIP + "/steps", "/api/shelf", "/api/docs/video-service"}) {
            var response = get(path, MARA);

            assertRefused(response, 502, "upstream-unavailable");
            assertThat(response.body()).contains("\"service\":\"" + (path.endsWith("steps") ? "processing" : "video") + "-service\"")
                    .doesNotContain("127.0.0.1", ".invalid");
        }
    }

    @Test
    void theGatewayItselfAnswers() {
        assertThat(get("/", null).statusCode()).isEqualTo(200);
        assertThat(get("/api/meta", null).statusCode()).isEqualTo(200);
        var health = get("/api/system/health", null);
        assertThat(health.statusCode()).isEqualTo(200);
        assertThat(health.body()).contains("\"status\":\"DEGRADED\"", "\"gateway\":\"UP\"", "\"video-service\":\"DOWN\"",
                "\"processing-service\":\"DOWN\"");
    }
}
