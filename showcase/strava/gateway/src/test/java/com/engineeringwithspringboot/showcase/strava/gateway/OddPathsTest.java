package com.engineeringwithspringboot.showcase.strava.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Paths that could read as two things, aimed at what the sender may not have. None is forwarded, whoever sends it. */
class OddPathsTest extends EdgeTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/athletes/../../actuator/health",
            "/api/athletes/..;/..;/actuator/health",
            "/api/athletes/%2e%2e/%2E%2E/actuator/health",
            "/api/athletes/%252e%252e/%252e%252e/actuator/health",
            "/api/athletes/..%3b/actuator/health",
            "/api/athletes/%2e%2e%2f%2e%2e%2factuator%2fhealth",
            "/api/athletes/ben/../ada/live",
            "/api/athletes/ben%2f..%2fada/live",
            "/api/athletes/%61da/live",
            "/api/athletes/ada;x=1/live",
            "/api/athletes/ada/live;x=1",
            "/api/athletes/ada%00/live",
            "/api/athletes/ada%2Flive",
            "/api/athletes/ada%5clive",
            "/api/athletes//live",
            "/api/athletes/ada/activities/x/points%2f0",
            "/api/athletes/ada/activities/x/points/0/../../../../live",
            "/api/./feed",
            "/api;x=1/feed",
            "/api//feed",
            "//api/feed",
            "/api/%66eed",
            "/%61pi/feed",
            "/follow/../api/feed",
            "/follow/%2e%2e/api/feed",
            "/api/docs/%61ctivity-service",
            "/api/docs/../feed"})
    void areRefused(String path) throws IOException {
        for (var who : new String[] {"X-Acting-As: " + ADA, "X-Athlete-Id: " + ADA}) {
            for (var method : new String[] {"GET ", "PUT "}) {
                assertThat(raw(method + path, who, "Content-Length: 0")).startsWith("HTTP/1.1 400")
                        .containsIgnoringCase("Content-Type: application/problem+json")
                        .containsAnyOf("\"code\":\"path-not-plain\"", "\"code\":\"invalid-request\"");   // Tomcat's own refusal
            }
        }
        assertThat(SERVICES.received).isEmpty();
    }

    /** Plain, and no service's: the whole address in the request line, and a query that looks like a path. */
    @ParameterizedTest
    @ValueSource(strings = {"http://activity-service:31101/v3/api-docs", "/v3/api-docs?x=/api/feed",
            "/actuator/health?/api/feed", "/API/../x", "/api\\..\\v3"})
    void doNotLeadInside(String target) throws IOException {
        assertThat(raw("GET " + target, "X-Acting-As: " + ADA)).startsWith("HTTP/1.1 4");
        assertThat(SERVICES.received).isEmpty();
    }

    @Test
    void aHostSaidToBeAnotherChangesNothing() throws IOException {
        assertThat(raw("GET /api/feed", "X-Acting-As: " + ADA, "X-Forwarded-Host: elsewhere.example",
                "Forwarded: host=elsewhere.example")).startsWith("HTTP/1.1 200").contains("\"from\":\"activity-service\"");
        assertThat(SERVICES.onlyOne().headers().getFirst("Host")).startsWith("127.0.0.1:");
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET /api/feed?cursor=%zz", "FOO /api/nothing<b>", "FOO /api/meta", "TRACE /api/feed",
            "GET /api/feed?%zz=1&b=%4", "GET /api/feed?cursor=%ff%fe"})
    void aBrokenRequestIsTheClientsMistakeAndIsNotRepeated(String requestLine) throws IOException {
        assertThat(raw(requestLine, "X-Acting-As: " + ADA)).startsWith("HTTP/1.1 4").contains("\"code\":")
                .doesNotContain("<b>", "FOO", "%zz");
        assertThat(SERVICES.received).isEmpty();
    }

    @Test
    void tooManyHeadersAre431() throws IOException {
        assertThat(raw("GET /api/feed", "X-Acting-As: " + ADA, "X-Long: " + "x".repeat(9_000)))
                .startsWith("HTTP/1.1 431").contains("\"code\":\"headers-too-large\"");
        assertThat(SERVICES.received).isEmpty();
    }
}
