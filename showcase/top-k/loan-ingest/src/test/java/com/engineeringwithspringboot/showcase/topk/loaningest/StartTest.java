package com.engineeringwithspringboot.showcase.topk.loaningest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.topk.loaningest.support.App;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** It starts while Kafka is away. */
class StartTest {

    @Test
    void itAnswersItsProbesOnItsOwnPort() {
        try (var app = new App()) {
            assertThat(app.manage("/actuator/health/liveness").statusCode()).isEqualTo(200);
            assertThat(app.manage("/actuator/health/readiness").statusCode()).as("it can't do its job yet").isEqualTo(503);
            assertThat(app.manage("/actuator/prometheus").body()).contains("jvm_memory_used_bytes");
            assertThat(app.get("/actuator/health").statusCode()).as("the actuator, on the public port").isEqualTo(401);
        }
    }

    /** With a variable that isn't set, or is still what .env.example says, it doesn't start, and says which one. */
    @ParameterizedTest
    @ValueSource(strings = "DESK_PASS_KEY")
    void notWithoutItsSecret(String variable) {
        for (var setting : new String[] {variable, variable + "=", variable + "=change-me"}) {
            assertThatThrownBy(() -> new App(setting).close()).as(setting)
                    .rootCause().hasMessageContaining("at least 32 characters").hasMessageNotContaining("change-me");
        }
    }

    /** One with a mistake in it would block nobody. */
    @Test
    void notWithABlockedDeskThatIsNone() {
        assertThatThrownBy(() -> new App("BLOCKED_DESKS=desk-13,Desk 14").close()).rootCause().hasMessageContaining("BLOCKED_DESKS");
    }
}
