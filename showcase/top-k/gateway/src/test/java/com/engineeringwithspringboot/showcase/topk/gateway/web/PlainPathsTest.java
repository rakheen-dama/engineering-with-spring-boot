package com.engineeringwithspringboot.showcase.topk.gateway.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PlainPathsTest {

    @ParameterizedTest
    @ValueSource(strings = {"/", "/api/rides", "/v1/titles/A.b_c:d-1", "/v1/sheets/hour/2026-12-30T13Z/csv", "/sheets/caf%C3%A9",
            "/assets/index-a.b.js", "/swagger-ui/index.html"})
    void pass(String path) {
        assertThat(PlainPaths.plain(path)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/../actuator", "/api/..;/actuator", "/api/%2e%2e/actuator",
            "/api/%2E%2E;/actuator", "/api/./rides", "/api;x=1/rides", "/api//rides", "//api/rides", "/%61pi/rides",
            "/v1/%73heets", "/v1/titles/a%3Ab", "/v1/titles/a%2fb"})
    void areRefused(String path) {
        assertThat(PlainPaths.plain(path)).isFalse();
    }
}
