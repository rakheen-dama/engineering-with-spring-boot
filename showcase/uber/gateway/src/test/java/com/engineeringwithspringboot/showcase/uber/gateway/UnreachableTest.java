package com.engineeringwithspringboot.showcase.uber.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** One service has no process behind its address, the other not even an address: 502 for each, and the others go on. */
@TestPropertySource(properties = {
        "gateway.services.location-service.url=http://127.0.0.1:9", "gateway.services.location-service.health-url=http://127.0.0.1:9",
        "gateway.services.ride-service.url=http://ride-service.invalid:31101",
        "gateway.services.ride-service.health-url=http://ride-service.invalid:31151"})
class UnreachableTest extends EdgeTest {

    @Test
    void eachIsNamedAndNothingAboutWhereItIs() {
        for (var path : new String[] {POSITION, "/api/rides", "/api/docs/ride-service"}) {
            var response = get(path, ADA);

            assertRefused(response, 502, "upstream-unavailable");
            assertThat(response.body()).contains("\"service\":\"" + (path.equals(POSITION) ? "location" : "ride") + "-service\"")
                    .doesNotContain("127.0.0.1", ".invalid");
        }
    }

    @Test
    void theGatewayItselfAnswersAndSoDoTheOthers() {
        assertThat(get("/api/city", GWEN).statusCode()).isEqualTo(200);
        assertThat(get("/", null).statusCode()).isEqualTo(200);
        assertThat(get("/api/meta", null).statusCode()).isEqualTo(200);
        var health = get("/api/system/health", null);
        assertThat(health.statusCode()).isEqualTo(200);
        assertThat(health.body()).contains("\"status\":\"DEGRADED\"", "\"gateway\":\"UP\"", "\"ride-service\":\"DOWN\"",
                "\"location-service\":\"DOWN\"");
    }
}
