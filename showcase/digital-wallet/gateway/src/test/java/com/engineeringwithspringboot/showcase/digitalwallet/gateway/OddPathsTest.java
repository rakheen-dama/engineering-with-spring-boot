package com.engineeringwithspringboot.showcase.digitalwallet.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Paths that could read as two things, aimed at what the sender may not have. None is forwarded, whoever sends it. */
class OddPathsTest extends EdgeTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/wallet/../../internal/postings",
            "/api/wallet/..;/..;/internal/postings",
            "/api/wallet/%2e%2e/%2E%2E/internal/postings",
            "/api/movements/..%3b/internal/postings",
            "/api/movements/%2e%2e%2f%2e%2e%2finternal%2fpostings",
            "/api/movements/../books/ledger",
            "/api/movements/%2e%2e/books/ledger",
            "/api/./books/ledger",
            "/api;x=1/books/ledger",
            "/api/books;x=1/ledger",
            "/api//books/ledger",
            "//api/books/ledger",
            "/api/%62ooks/ledger",
            "/api/b%6Foks/ledger",
            "/%61pi/books/ledger",
            "/%69nternal/postings",
            "/internal/../api/books/ledger",
            "/api/%64emo/network/faults",
            "/webhooks/../internal/postings",
            "/webhooks/%70ayments"})
    void areRefused(String path) throws IOException {
        for (var who : new String[] {"X-Acting-As: " + ADA, "X-Acting-As: " + OPERATOR, "X-User-Id: " + OPERATOR}) {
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
    @ValueSource(strings = {"http://wallet-service:31101/internal/postings", "/internal/postings?x=/api/wallet", "/API/../x"})
    void doNotLeadInside(String target) throws IOException {
        assertThat(raw("GET " + target, "X-Acting-As: " + ADA)).startsWith("HTTP/1.1 4");
        assertThat(SERVICES.received).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET /api/wallet?cursor=%zz", "FOO /api/nothing<b>", "FOO /api/meta", "TRACE /api/wallet", "GET /api/wallet?%zz=1&b=%4",
            "GET /api/wallet?cursor=%ff%fe"})
    void aBrokenRequestIsTheClientsMistakeAndIsNotRepeated(String requestLine) throws IOException {
        assertThat(raw(requestLine, "X-Acting-As: " + ADA)).startsWith("HTTP/1.1 4").contains("\"code\":")
                .doesNotContain("<b>", "FOO", "%zz");
        assertThat(SERVICES.received).isEmpty();
    }
}
