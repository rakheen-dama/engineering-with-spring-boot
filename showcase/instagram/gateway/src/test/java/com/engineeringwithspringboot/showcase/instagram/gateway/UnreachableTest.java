package com.engineeringwithspringboot.showcase.instagram.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** One service has no process behind its address, the other not even an address: 502 for each, and the others go on. */
@TestPropertySource(properties = {
        "gateway.services.feed-service.url=http://127.0.0.1:9", "gateway.health.feed-api=http://127.0.0.1:9",
        "gateway.services.post-service.url=http://post-service.invalid:31101",
        "gateway.health.post-service=http://post-service.invalid:31151"})
class UnreachableTest extends EdgeTest {

    @Test
    void eachIsNamedAndNothingAboutWhereItIs() {
        for (var path : new String[] {FEED, "/api/drafts", "/api/docs/post-service"}) {
            var response = get(path, BEN);

            assertRefused(response, 502, "upstream-unavailable");
            assertThat(response.body()).contains("\"service\":\"" + (path.equals(FEED) ? "feed" : "post") + "-service\"")
                    .doesNotContain("127.0.0.1", ".invalid");
        }
    }

    @Test
    void theGatewayItselfAnswersAndSoDoTheOthers() {
        assertThat(get("/api/people", BEN).statusCode()).isEqualTo(200);
        assertThat(get("/", null).statusCode()).isEqualTo(200);
        assertThat(get("/api/meta", null).statusCode()).isEqualTo(200);
        var health = get("/api/system/health", null);
        assertThat(health.statusCode()).isEqualTo(200);
        assertThat(health.body()).contains("\"status\":\"DEGRADED\"", "\"gateway\":\"UP\"", "\"post-service\":\"DOWN\"",
                "\"feed-api\":\"DOWN\"", "\"feed-worker\":\"UP\"");
    }
}
