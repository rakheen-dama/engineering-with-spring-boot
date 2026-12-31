package com.engineeringwithspringboot.showcase.uber.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Paths that could read as two things, aimed at what the sender may not have. None is forwarded, whoever sends it. */
class OddPathsTest extends EdgeTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/rides/../../actuator/health",
            "/api/rides/..;/..;/actuator/health",
            "/api/rides/%2e%2e/%2E%2E/actuator/health",
            "/api/rides/%252e%252e/%252e%252e/actuator/health",
            "/api/rides/..%3b/actuator/health",
            "/api/rides/%2e%2e%2f%2e%2e%2factuator%2fhealth",
            "/api/rides/x/../../driver",
            "/api/rides/x%2f..%2fcurrent",
            "/api/%64ispatch/rides",
            "/api/rides/x;x=1/car",
            "/api/dispatch/rides;x=1",
            "/api/rides/x%00/car",
            "/api/rides/x%2Fcar",
            "/api/rides/x%5ccar",
            "/api/rides//car",
            "/api/city/partners%2fmaps",
            "/api/rides/x/cancel/../../../dispatch/rides",
            "/api/./rides",
            "/api;x=1/rides",
            "/api//rides",
            "//api/rides",
            "/api/%72ides",
            "/%61pi/rides",
            "/drive/../api/rides",
            "/drive/%2e%2e/api/rides",
            "/api/docs/%72ide-service",
            "/api/docs/../dispatch/rides"})
    void areRefused(String path) throws IOException {
        for (var who : new String[] {"X-Acting-As: " + ADA, "X-User-Id: " + ADA}) {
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
    @ValueSource(strings = {"http://ride-service:31101/v3/api-docs", "/v3/api-docs?x=/api/rides",
            "/actuator/health?/api/rides", "/API/../x", "/api\\..\\v3"})
    void doNotLeadInside(String target) throws IOException {
        assertThat(raw("GET " + target, "X-Acting-As: " + ADA)).startsWith("HTTP/1.1 4");
        assertThat(SERVICES.received).isEmpty();
    }

    @Test
    void aHostSaidToBeAnotherChangesNothing() throws IOException {
        assertThat(raw("GET /api/rides", "X-Acting-As: " + ADA, "X-Forwarded-Host: elsewhere.example",
                "Forwarded: host=elsewhere.example")).startsWith("HTTP/1.1 200").contains("\"from\":\"ride-service\"");
        assertThat(SERVICES.onlyOne().headers().getFirst("Host")).startsWith("127.0.0.1:");
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET /api/rides?cursor=%zz", "FOO /api/nothing<b>", "FOO /api/meta", "TRACE /api/rides",
            "GET /api/rides?%zz=1&b=%4", "GET /api/rides?cursor=%ff%fe"})
    void aBrokenRequestIsTheClientsMistakeAndIsNotRepeated(String requestLine) throws IOException {
        assertThat(raw(requestLine, "X-Acting-As: " + ADA)).startsWith("HTTP/1.1 4").contains("\"code\":")
                .doesNotContain("<b>", "FOO", "%zz");
        assertThat(SERVICES.received).isEmpty();
    }

    @Test
    void tooManyHeadersAre431() throws IOException {
        assertThat(raw("GET /api/rides", "X-Acting-As: " + ADA, "X-Long: " + "x".repeat(9_000)))
                .startsWith("HTTP/1.1 431").contains("\"code\":\"headers-too-large\"");
        assertThat(SERVICES.received).isEmpty();
    }
}
