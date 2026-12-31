package com.engineeringwithspringboot.showcase.topk.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.topk.gateway.support.App;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** It starts by itself, without any of the services behind it, and serves the page from its jar. */
class StartTest {

    @Test
    void itAnswersItsProbesOnItsOwnPort() {
        try (var app = new App()) {
            for (var probe : new String[] {"liveness", "readiness"}) {
                var answer = app.manage("/actuator/health/" + probe);
                assertThat(answer.statusCode()).as(probe).isEqualTo(200);
                assertThat(answer.body()).contains("\"status\":\"UP\"");
            }
            assertThat(app.manage("/actuator/prometheus").body()).contains("jvm_memory_used_bytes");
            assertThat(app.get("/actuator/health").statusCode()).as("the actuator, on the public port").isEqualTo(404);
            assertThat(app.get("/").body()).contains("<title>Dueslip").contains("<div id=\"root\">");
        }
    }

    @Test
    void withoutTheDemoTheDesksAreNotThere() {
        try (var app = new App("DEMO=false", "GATEWAY_TO_DESKS_TOKEN")) {
            var gateway = app.context.getBean(GatewayProperties.class);
            assertThat(gateway.services()).containsOnlyKeys("loan-ingest", "top-titles");
            assertThat(gateway.unrouted()).containsOnlyKeys("loan-counter");
            assertThat(gateway.toString()).doesNotContain("test-token");
        }
    }

    @Test
    void notWithOneTokenForTwoServices() {
        assertThatThrownBy(() -> new App("GATEWAY_TO_TITLES_TOKEN=test-token-of-loan-ingest").close())
                .rootCause().hasMessageContaining("same caller token").hasMessageNotContaining("test-token");
    }

    /** With a variable that isn't set, or is still what .env.example says, it doesn't start, and says which one. */
    @ParameterizedTest
    @ValueSource(strings = {"GATEWAY_TO_INGEST_TOKEN", "GATEWAY_TO_TITLES_TOKEN", "GATEWAY_TO_DESKS_TOKEN"})
    void notWithoutItsSecret(String variable) {
        for (var setting : new String[] {variable, variable + "=", variable + "=change-me"}) {
            assertThatThrownBy(() -> new App(setting).close()).as(setting)
                    .rootCause().hasMessageContaining("at least 16 characters").hasMessageNotContaining("change-me");
        }
    }
}
