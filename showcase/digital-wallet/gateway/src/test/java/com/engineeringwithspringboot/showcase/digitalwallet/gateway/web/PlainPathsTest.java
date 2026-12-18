package com.engineeringwithspringboot.showcase.digitalwallet.gateway.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PlainPathsTest {

    @ParameterizedTest
    @ValueSource(strings = {"/", "/api/wallet", "/api/people/ada-b", "/api/movements/mv_a", "/webhooks/payments",
            "/assets/index-a.b.js", "/swagger-ui/index.html"})
    void pass(String path) {
        assertThat(PlainPaths.plain(path)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/../internal/postings", "/api/..;/internal/postings", "/api/%2e%2e/internal/postings",
            "/api/%2E%2E;/internal", "/api/./wallet", "/api;x=1/wallet", "/api//wallet", "//api/wallet", "/%61pi/wallet",
            "/api/%77allet", "/api/people/a%2fb", "/webhooks/%70ayments"})
    void areRefused(String path) {
        assertThat(PlainPaths.plain(path)).isFalse();
    }
}
