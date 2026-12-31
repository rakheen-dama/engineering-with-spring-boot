package com.engineeringwithspringboot.showcase.topk.loancounter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.topk.loancounter.support.App;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** It starts while Kafka is away. */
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
        }
    }

    @Test
    void notWithMoreShardsThanPartitions() {
        assertThatThrownBy(() -> new App("COUNTER_DB_URLS=jdbc:a,jdbc:b,jdbc:c,jdbc:d,jdbc:e").close())
                .rootCause().hasMessageContaining("4 partitions and 5 shards");
    }

    /** With a variable that isn't set, or is still what .env.example says, it doesn't start, and says which one. */
    @ParameterizedTest
    @ValueSource(strings = "COUNTER_DB_PASSWORD")
    void notWithoutItsSecret(String variable) {
        for (var setting : new String[] {variable, variable + "=", variable + "=change-me"}) {
            assertThatThrownBy(() -> new App(setting).close()).as(setting)
                    .rootCause().hasMessageContaining("at least 16 characters").hasMessageNotContaining("change-me");
        }
    }
}
