package com.engineeringwithspringboot.showcase.uber.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.context.TestPropertySource;

/** As it is unless somebody switches it on ({@link SmokeTest} has the default): no one is anybody. */
@TestPropertySource(properties = "DEMO=false")
class DemoOffTest extends EdgeTest {

    @ParameterizedTest
    @MethodSource("com.engineeringwithspringboot.showcase.uber.gateway.RoutesTest#operations")
    void everythingIs401AndThereIsNoCity(RoutesTest.Operation operation) {
        var city = operation.service().equals(Services.CITY);
        for (var who : new String[] {null, ADA, GWEN}) {
            assertRefused(send(request(operation.method(), operation.path(), who)), city ? 404 : 401,
                    city ? "not-found" : "not-signed-in");
        }
        assertThat(SERVICES.received).isEmpty();
    }

    @Test
    void theRestWorksAndSaysSo() {
        assertThat(get("/api/meta", null).body()).contains("\"demo\":false");
        assertThat(get("/api/system/health", null).body()).isEqualTo("{\"status\":\"UP\",\"services\":{\"gateway\":\"UP\","
                + "\"ride-service\":\"UP\",\"location-service\":\"UP\",\"matching-service\":\"UP\"}}");
        assertRefused(get("/api/docs/city", null), 404, "not-found");
        assertThat(get("/api/docs/gateway/swagger-config", null).body()).contains("/api/docs/ride-service").doesNotContain("/api/docs/city");
        assertThat(get("/", null).statusCode()).isEqualTo(200);
        assertRefused(get("/api/nothing", null), 404, "not-found");
    }
}
