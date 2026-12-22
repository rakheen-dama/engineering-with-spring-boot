package com.engineeringwithspringboot.showcase.strava.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.context.TestPropertySource;

/** As it is unless somebody switches it on ({@link SmokeTest} has the default): no one is anybody. */
@TestPropertySource(properties = "DEMO=false")
class DemoOffTest extends EdgeTest {

    @ParameterizedTest
    @MethodSource("com.engineeringwithspringboot.showcase.strava.gateway.RoutesTest#operations")
    void everythingIs401AlsoThePeopleAndThereAreNoCompanions(RoutesTest.Operation operation) {
        var companions = operation.service().equals(Services.COMPANIONS);
        for (var who : new String[] {null, ADA}) {
            assertRefused(send(request(operation.method(), operation.path(), who)), companions ? 404 : 401,
                    companions ? "not-found" : "not-signed-in");
        }
        assertThat(SERVICES.received).isEmpty();
    }

    @Test
    void theRestWorksAndSaysSo() {
        assertThat(get("/api/meta", null).body()).contains("\"demo\":false");
        assertThat(get("/api/system/health", null).body()).isEqualTo("{\"status\":\"UP\",\"services\":{\"gateway\":\"UP\","
                + "\"activity-service\":\"UP\",\"live-service\":\"UP\",\"leaderboard-service\":\"UP\"}}");
        assertRefused(get("/api/docs/companions", null), 404, "not-found");
        assertThat(get("/", null).statusCode()).isEqualTo(200);
        assertRefused(get("/api/nothing", null), 404, "not-found");
    }
}
