package com.engineeringwithspringboot.showcase.topk.loancounter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.topk.loancounter.shards.CannotCount;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shards;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.App;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Databases;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Postgres;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** It starts while Kafka and its databases are away, and not at all with settings that make no sense. */
class StartTest {

    @Test
    void itAnswersItsProbesOnItsOwnPort() {
        try (var app = new App()) {
            assertThat(app.manage("/actuator/health/liveness").body()).contains("\"status\":\"UP\"");
            assertThat(app.manage("/actuator/health/readiness").statusCode()).as("ready, with nothing there").isEqualTo(503);
            assertThat(app.manage("/actuator/prometheus").body()).contains("jvm_memory_used_bytes");
            assertThat(app.get("/actuator/health").statusCode()).as("the actuator, on the public port").isEqualTo(404);
        }
    }

    @Test
    void jobsLeaveNoTraces() {
        try (var app = new App()) {
            var observations = app.context.getBean(ObservationRegistry.class);
            assertThat(Observation.createNotStarted("tasks.scheduled.execution", observations).isNoop()).isTrue();
            assertThat(Observation.createNotStarted("something.else", observations).isNoop()).isFalse();
        }
    }

    @Test
    void notWithMoreShardsThanPartitions() {
        assertThatThrownBy(() -> new App("COUNTER_DB_URLS=jdbc:a,jdbc:b,jdbc:c,jdbc:d,jdbc:e").close())
                .rootCause().hasMessageContaining("4 partitions and 5 shards");
    }

    @Test
    void notWithDaysThatBeginBetweenTwoHours() {
        assertThatThrownBy(() -> new App("NETWORK_TIME_ZONE=Asia/Kolkata").close()).rootCause().hasMessageContaining("NETWORK_TIME_ZONE");
        assertThatThrownBy(() -> new App("NETWORK_TIME_ZONE=Mars/Olympus").close()).rootCause().hasMessageContaining("Mars/Olympus");
    }

    /** The shards were made for London. */
    @Test
    void notWithOtherShardsThanBefore() {
        var urls = "COUNTER_DB_URLS=" + String.join(",", Postgres.newShards(2));
        ready(urls);
        assertThatThrownBy(() -> ready(urls, "NETWORK_TIME_ZONE=Europe/Oslo")).rootCause().isInstanceOf(CannotCount.class)
                .hasMessageContaining("Europe/London");
    }

    /** Starts it and waits for its shards. One that is slow to answer is refused after the start, and not by it. */
    private static void ready(String... settings) {
        var all = new ArrayList<>(List.of("COUNTER_DB_PASSWORD=" + Postgres.PASSWORD));
        all.addAll(List.of(settings));
        try (var app = new App(all.toArray(String[]::new))) {
            Databases.awaitReady(app.context.getBean(Shards.class));
        } catch (CannotCount e) {
            throw new IllegalStateException(e);
        }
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
