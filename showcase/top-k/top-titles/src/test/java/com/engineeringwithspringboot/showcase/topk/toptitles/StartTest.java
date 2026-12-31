package com.engineeringwithspringboot.showcase.topk.toptitles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.topk.toptitles.support.App;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** It starts while Kafka and Redis are away. */
class StartTest {

    @Test
    void itAnswersItsProbesOnItsOwnPort() {
        try (var app = new App()) {
            assertThat(app.alive()).isTrue();
            assertThat(app.ready()).as("there are no figures").isFalse();
            assertThat(app.manage("/actuator/prometheus").text()).contains("jvm_memory_used_bytes", "api_requests_refused");
            App.isProblem(app.api.get("/actuator/health"), 403, "caller-not-allowed");
            App.isProblem(app.api.board("today"), 503, "figures-unavailable");
        }
    }

    /** With a variable that isn't set, or is still what .env.example says, it doesn't start, and says which one. */
    @ParameterizedTest
    @ValueSource(strings = {"TITLES_REDIS_PASSWORD", "GATEWAY_TO_TITLES_TOKEN"})
    void notWithoutItsSecret(String variable) {
        for (var setting : new String[] {variable, variable + "=", variable + "=change-me"}) {
            assertThatThrownBy(() -> new App(setting).close()).as(setting)
                    .rootCause().hasMessageContaining("at least 16 characters").hasMessageNotContaining("change-me");
        }
    }
}
