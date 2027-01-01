package com.engineeringwithspringboot.showcase.topk.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.context.TestPropertySource;

/** As it is unless somebody switches it on: no desks to play with, and the counting room is closed. */
@TestPropertySource(properties = {"DEMO=false", "COUNTING_ROOM=false"})
class DemoOffTest extends EdgeTest {

    @ParameterizedTest
    @MethodSource("com.engineeringwithspringboot.showcase.topk.gateway.RoutesTest#operations")
    void whatIsSwitchedOffIsNotThere(RoutesTest.Operation operation) {
        boolean off = operation.path().startsWith("/api/");
        for (var method : new String[] {operation.method(), "GET", "POST"}) {
            if (off) {
                assertRefused(send(request(method, operation.path())), 404, "not-found");
            }
        }
        if (!off) {
            assertThat(send(request(operation.method(), operation.path())).statusCode()).isEqualTo(200);
        }
        assertThat(SERVICES.received).hasSize(off ? 0 : 1);
    }

    @Test
    void theRestWorksAndSaysSo() {
        assertThat(get("/api/meta").body()).contains("\"demo\":false", "\"countingRoom\":false");
        assertThat(get("/api/system/health").body()).isEqualTo("{\"status\":\"UP\",\"services\":{\"gateway\":\"UP\","
                + "\"loan-ingest\":\"UP\",\"top-titles\":\"UP\",\"loan-counter\":\"UP\"}}");
        assertRefused(get("/api/docs/desks"), 404, "not-found");
        assertThat(get("/api/docs/gateway/swagger-config").body()).contains("/api/docs/loan-ingest").doesNotContain("/api/docs/desks");
        assertThat(get("/").statusCode()).isEqualTo(200);
    }

    /** What the docs say is what this address answers. */
    @Test
    void theDocsDoNotSpeakOfTheCountingRoom() {
        SERVICES.answer(Services.TITLES, exchange -> Services.json(exchange, 200,
                "{\"openapi\":\"3.1.0\",\"paths\":{\"/v1/sheets\":{\"get\":{}},\"/api/counting\":{\"get\":{}}}}"));

        assertThat(get("/api/docs/top-titles").body()).contains("/v1/sheets").doesNotContain("/api/counting");
    }
}
