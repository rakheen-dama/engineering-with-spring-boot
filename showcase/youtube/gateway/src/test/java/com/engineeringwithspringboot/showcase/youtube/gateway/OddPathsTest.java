package com.engineeringwithspringboot.showcase.youtube.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Paths that could read as two things, aimed at what the sender may not have. None is forwarded, whoever sends it. */
class OddPathsTest extends EdgeTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/clips/../../internal/clips/waiting",
            "/api/clips/..;/..;/internal/clips/waiting",
            "/api/clips/%2e%2e/%2E%2E/internal/clips/waiting",
            "/api/clips/%252e%252e/%252e%252e/internal/clips/waiting",
            "/api/clips/..%3b/internal/clips/waiting",
            "/api/clips/%2e%2e%2f%2e%2e%2finternal%2fclips%2fwaiting",
            "/api/clips/..%2f..%2fstorage-events",
            "/api/clips/" + CLIP + "/../../uploads",
            "/api/clips/" + CLIP + ";x=1/steps",
            "/api/clips/" + CLIP + "/steps;x=1",
            "/api/./uploads",
            "/api;x=1/uploads",
            "/api//uploads",
            "//api/uploads",
            "/api/%75ploads",
            "/api/clips/%36f1c9d3e-2b4a-4c8d-9e0f-1a2b3c4d5e6f",
            "/%61pi/uploads",
            "/%69nternal/clips/waiting",
            "/%73torage-events",
            "/internal/../api/uploads",
            "/clips/../internal/clips/waiting",
            "/clips/%2e%2e/api/uploads",
            "/api/docs/%76ideo-service",
            "/api/docs/../uploads"})
    void areRefused(String path) throws IOException {
        for (var who : new String[] {"X-Acting-As: " + MARA, "X-User-Id: " + MARA}) {
            for (var method : new String[] {"GET ", "POST "}) {
                assertThat(raw(method + path, who, "Content-Length: 0")).startsWith("HTTP/1.1 400")
                        .containsIgnoringCase("Content-Type: application/problem+json")
                        .containsAnyOf("\"code\":\"path-not-plain\"", "an encoded slash in the path");   // Tomcat's own refusal
            }
        }
        assertThat(SERVICES.received).isEmpty();
    }

    /** Plain, and no service's: the whole address in the request line, and a query that looks like a path. */
    @ParameterizedTest
    @ValueSource(strings = {"http://video-service:31101/internal/clips/waiting", "/internal/clips/waiting?x=/api/shelf",
            "/storage-events?/api/shelf", "/API/../x", "/api\\..\\internal"})
    void doNotLeadInside(String target) throws IOException {
        assertThat(raw("GET " + target, "X-Acting-As: " + MARA)).startsWith("HTTP/1.1 4");
        assertThat(SERVICES.received).isEmpty();
    }

    @Test
    void aHostSaidToBeAnotherChangesNothing() throws IOException {
        assertThat(raw("GET /api/shelf", "X-Acting-As: " + MARA, "X-Forwarded-Host: elsewhere.example",
                "Forwarded: host=elsewhere.example")).startsWith("HTTP/1.1 200").contains("\"from\":\"video-service\"");
        assertThat(SERVICES.onlyOne().headers().getFirst("Host")).startsWith("127.0.0.1:");
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET /api/bench/clips?cursor=%zz", "FOO /api/nothing<b>", "FOO /api/meta", "TRACE /api/shelf",
            "GET /api/bench/clips?%zz=1&b=%4", "GET /api/bench/clips?cursor=%ff%fe"})
    void aBrokenRequestIsTheClientsMistakeAndIsNotRepeated(String requestLine) throws IOException {
        assertThat(raw(requestLine, "X-Acting-As: " + MARA)).startsWith("HTTP/1.1 4").contains("\"code\":")
                .doesNotContain("<b>", "FOO", "%zz");
        assertThat(SERVICES.received).isEmpty();
    }

    @Test
    void tooManyHeadersAre431() throws IOException {
        assertThat(raw("GET /api/shelf", "X-Acting-As: " + MARA, "X-Long: " + "x".repeat(9_000)))
                .startsWith("HTTP/1.1 431").contains("\"code\":\"headers-too-large\"");
        assertThat(SERVICES.received).isEmpty();
    }
}
