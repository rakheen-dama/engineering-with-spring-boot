package com.engineeringwithspringboot.showcase.topk.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Paths that could read as two things, aimed at what the sender may not have. None is forwarded. */
class OddPathsTest extends EdgeTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "/v1/sheets/../../actuator/health",
            "/v1/sheets/..;/..;/actuator/health",
            "/v1/sheets/%2e%2e/%2E%2E/actuator/health",
            "/v1/sheets/%252e%252e/%252e%252e/actuator/health",
            "/v1/sheets/..%3b/actuator/health",
            "/v1/sheets/%2e%2e%2f%2e%2e%2factuator%2fhealth",
            "/v1/sheets/x/../../loans",
            "/v1/sheets/x%2f..%2fday",
            "/api/%63ounting",
            "/v1/titles/loan%3A1",
            "/v1/sheets/x;x=1/csv",
            "/api/counting;x=1",
            "/v1/sheets/x%00/csv",
            "/v1/sheets/x%2Fcar",
            "/v1/sheets/x%5ccar",
            "/v1/sheets//csv",
            "/api/demo%2fdesks",
            "/v1/sheets/x/csv/../../../../api/counting",
            "/v1/./sheets",
            "/v1;x=1/sheets",
            "/v1//sheets",
            "//v1/sheets",
            "/v1/%73heets",
            "/%761/sheets",
            "/sheets/../v1/sheets",
            "/sheets/%2e%2e/v1/sheets",
            "/api/docs/%6coan-ingest",
            "/api/docs/../counting"})
    void areRefused(String path) throws IOException {
        for (var method : new String[] {"GET ", "PUT "}) {
            assertThat(raw(method + path, "Content-Length: 0")).startsWith("HTTP/1.1 400")
                    .containsIgnoringCase("Content-Type: application/problem+json")
                    .containsAnyOf("\"code\":\"path-not-plain\"", "\"code\":\"invalid-request\"");   // Tomcat's own refusal
        }
        assertThat(SERVICES.received).isEmpty();
    }

    /** Plain, and no service's: the whole address in the request line, and a query that looks like a path. */
    @ParameterizedTest
    @ValueSource(strings = {"http://loan-ingest:31101/v3/api-docs", "/v3/api-docs?x=/v1/sheets",
            "/actuator/health?/v1/sheets", "/V1/../x", "/v1\\..\\v3"})
    void doNotLeadInside(String target) throws IOException {
        assertThat(raw("GET " + target)).startsWith("HTTP/1.1 4");
        assertThat(SERVICES.received).isEmpty();
    }

    @Test
    void aHostSaidToBeAnotherChangesNothing() throws IOException {
        assertThat(raw("GET /v1/sheets", "X-Forwarded-Host: elsewhere.example",
                "Forwarded: host=elsewhere.example")).startsWith("HTTP/1.1 200").contains("\"from\":\"top-titles\"");
        assertThat(SERVICES.onlyOne().headers().getFirst("Host")).startsWith("127.0.0.1:");
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET /v1/sheets?cursor=%zz", "FOO /api/nothing<b>", "FOO /api/meta", "TRACE /v1/sheets",
            "GET /v1/sheets?%zz=1&b=%4", "GET /v1/sheets?cursor=%ff%fe"})
    void aBrokenRequestIsTheClientsMistakeAndIsNotRepeated(String requestLine) throws IOException {
        assertThat(raw(requestLine)).startsWith("HTTP/1.1 4").contains("\"code\":")
                .doesNotContain("<b>", "FOO", "%zz");
        assertThat(SERVICES.received).isEmpty();
    }

    @Test
    void tooManyHeadersAre431() throws IOException {
        assertThat(raw("GET /v1/sheets", "X-Long: " + "x".repeat(9_000)))
                .startsWith("HTTP/1.1 431").contains("\"code\":\"headers-too-large\"");
        assertThat(SERVICES.received).isEmpty();
    }
}
