package com.engineeringwithspringboot.showcase.youtube.gateway.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PlainPathsTest {

    @ParameterizedTest
    @ValueSource(strings = {"/", "/api/shelf", "/api/clips/6f1c9d3e-2b4a-4c8d-9e0f-1a2b3c4d5e6f/steps",
            "/assets/index-a.b.js", "/swagger-ui/index.html"})
    void pass(String path) {
        assertThat(PlainPaths.plain(path)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/../internal/clips", "/api/..;/internal/clips", "/api/%2e%2e/internal/clips",
            "/api/%2E%2E;/internal", "/api/./shelf", "/api;x=1/shelf", "/api//shelf", "//api/shelf", "/%61pi/shelf",
            "/api/%73helf", "/api/clips/a%2fb"})
    void areRefused(String path) {
        assertThat(PlainPaths.plain(path)).isFalse();
    }
}
