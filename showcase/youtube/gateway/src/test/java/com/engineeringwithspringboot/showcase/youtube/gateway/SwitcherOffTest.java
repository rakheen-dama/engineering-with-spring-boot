package com.engineeringwithspringboot.showcase.youtube.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.context.TestPropertySource;

/** As it is unless somebody switches it on ({@link SmokeTest} has the default): no one is anybody. */
@TestPropertySource(properties = "DEMO_PEOPLE=false")
class SwitcherOffTest extends EdgeTest {

    @ParameterizedTest
    @MethodSource("com.engineeringwithspringboot.showcase.youtube.gateway.RoutesTest#operations")
    void everythingIs401AlsoThePeople(RoutesTest.Operation operation) {
        for (var who : new String[] {null, MARA}) {
            assertRefused(send(request(operation.method(), operation.path(), who)), 401, "not-signed-in");
        }
        assertThat(SERVICES.received).isEmpty();
    }

    @Test
    void theRestWorksAndSaysSo() {
        assertThat(get("/api/meta", null).body()).contains("\"people\":false");
        assertThat(get("/api/system/health", null).statusCode()).isEqualTo(200);
        assertThat(get("/", null).statusCode()).isEqualTo(200);
        assertRefused(get("/api/nothing", null), 404, "not-found");
    }
}
