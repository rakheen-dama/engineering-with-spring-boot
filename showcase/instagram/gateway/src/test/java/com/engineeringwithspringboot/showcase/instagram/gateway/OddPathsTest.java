package com.engineeringwithspringboot.showcase.instagram.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Paths that could read as two things, aimed at what the sender may not have. None is forwarded, whoever sends it. */
class OddPathsTest extends EdgeTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/drafts/../../actuator/health",
            "/api/drafts/..;/..;/actuator/health",
            "/api/drafts/%2e%2e/%2E%2E/actuator/health",
            "/api/drafts/%252e%252e/%252e%252e/actuator/health",
            "/api/drafts/..%3b/actuator/health",
            "/api/drafts/%2e%2e%2f%2e%2e%2factuator%2fhealth",
            "/api/drafts/../../internal/drafts",
            "/api/posts/..%2f..%2finternal%2fposts",
            "/api/people/%2e%2e/%2e%2e/internal/people",
            "/api/drafts/x/../../../storage-events",
            "/api/drafts/x/../../feed",
            "/api/people/x%2f..%2f..%2ffeed",
            "/api/%66eed",
            "/api/drafts/x;x=1/steps",
            "/api/feed/newest;x=1",
            "/api/drafts/x%00/steps",
            "/api/drafts/x%2Fsteps",
            "/api/drafts/x%5csteps",
            "/api/drafts//steps",
            "/api/people%2fben",
            "/api/./drafts",
            "/api;x=1/drafts",
            "/api//drafts",
            "//api/drafts",
            "//internal/drafts",
            "/api/%64rafts",
            "/%61pi/drafts",
            "/%69nternal/posts",
            "/drafts/../api/drafts",
            "/drafts/%2e%2e/api/drafts",
            "/api/docs/%70ost-service",
            "/api/docs/../drafts"})
    void areRefused(String path) throws IOException {
        for (var who : new String[] {"X-Acting-As: " + ANA, "X-User-Id: " + ANA}) {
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
    @ValueSource(strings = {"http://post-service:31101/v3/api-docs", "/v3/api-docs?x=/api/drafts",
            "/actuator/health?/api/drafts", "/API/../x", "/api\\..\\v3"})
    void doNotLeadInside(String target) throws IOException {
        assertThat(raw("GET " + target, "X-Acting-As: " + ANA)).startsWith("HTTP/1.1 4");
        assertThat(SERVICES.received).isEmpty();
    }

    @Test
    void aHostSaidToBeAnotherChangesNothing() throws IOException {
        assertThat(raw("GET /api/drafts", "X-Acting-As: " + ANA, "X-Forwarded-Host: elsewhere.example",
                "Forwarded: host=elsewhere.example")).startsWith("HTTP/1.1 200").contains("\"from\":\"post-service\"");
        assertThat(SERVICES.onlyOne().headers().getFirst("Host")).startsWith("127.0.0.1:");
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET /api/drafts?cursor=%zz", "FOO /api/nothing<b>", "FOO /api/meta", "TRACE /api/drafts",
            "GET /api/drafts?%zz=1&b=%4", "GET /api/drafts?cursor=%ff%fe"})
    void aBrokenRequestIsTheClientsMistakeAndIsNotRepeated(String requestLine) throws IOException {
        assertThat(raw(requestLine, "X-Acting-As: " + ANA)).startsWith("HTTP/1.1 4").contains("\"code\":")
                .doesNotContain("<b>", "FOO", "%zz");
        assertThat(SERVICES.received).isEmpty();
    }

    @Test
    void tooManyHeadersAre431() throws IOException {
        assertThat(raw("GET /api/drafts", "X-Acting-As: " + ANA, "X-Long: " + "x".repeat(9_000)))
                .startsWith("HTTP/1.1 431").contains("\"code\":\"headers-too-large\"");
        assertThat(SERVICES.received).isEmpty();
    }
}
