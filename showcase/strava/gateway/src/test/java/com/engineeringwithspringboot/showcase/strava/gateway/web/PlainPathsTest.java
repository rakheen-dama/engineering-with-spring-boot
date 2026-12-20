package com.engineeringwithspringboot.showcase.strava.gateway.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PlainPathsTest {

    @ParameterizedTest
    @ValueSource(strings = {"/", "/api/feed", "/api/athletes/ada/activities/01a23067-3580-7000-8000-00000000a0da/points/0",
            "/assets/index-a.b.js", "/swagger-ui/index.html"})
    void pass(String path) {
        assertThat(PlainPaths.plain(path)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/../actuator", "/api/..;/actuator", "/api/%2e%2e/actuator",
            "/api/%2E%2E;/actuator", "/api/./shelf", "/api;x=1/shelf", "/api//shelf", "//api/feed", "/%61pi/shelf",
            "/api/%66eed", "/api/athletes/a%2fb"})
    void areRefused(String path) {
        assertThat(PlainPaths.plain(path)).isFalse();
    }
}
