package com.engineeringwithspringboot.showcase.strava.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** One service has no process behind its address, the other not even an address: 502 for each, and the others go on. */
@TestPropertySource(properties = {
        "gateway.services.live-service.url=http://127.0.0.1:9", "gateway.services.live-service.health-url=http://127.0.0.1:9",
        "gateway.services.activity-service.url=http://activity-service.invalid:31101",
        "gateway.services.activity-service.health-url=http://activity-service.invalid:31151"})
class UnreachableTest extends EdgeTest {

    @Test
    void eachIsNamedAndNothingAboutWhereItIs() {
        for (var path : new String[] {LIVE, "/api/feed", "/api/docs/activity-service"}) {
            var response = get(path, ADA);

            assertRefused(response, 502, "upstream-unavailable");
            assertThat(response.body()).contains("\"service\":\"" + (path.equals(LIVE) ? "live" : "activity") + "-service\"")
                    .doesNotContain("127.0.0.1", ".invalid");
        }
    }

    @Test
    void theGatewayItselfAnswersAndSoDoTheOthers() {
        assertThat(get("/api/leaderboards/RIDE", ADA).statusCode()).isEqualTo(200);
        assertThat(get("/", null).statusCode()).isEqualTo(200);
        assertThat(get("/api/meta", null).statusCode()).isEqualTo(200);
        var health = get("/api/system/health", null);
        assertThat(health.statusCode()).isEqualTo(200);
        assertThat(health.body()).contains("\"status\":\"DEGRADED\"", "\"gateway\":\"UP\"", "\"activity-service\":\"DOWN\"",
                "\"live-service\":\"DOWN\"");
    }
}
