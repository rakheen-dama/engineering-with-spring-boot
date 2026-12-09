package com.engineeringwithspringboot.flink.sinks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.flink.pipeline.ClickJob;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Episode 7: a Postgres sink must leave the same rows whether or not Flink replayed into it. */
public abstract class PostgresReplayContractTest extends ReplayScenario {

    @Autowired Map<String, ClickJob> strategies;

    protected abstract String strategy();

    @Test
    void aReplayAfterACrashDoesNotCountTwice() throws Exception {
        newRun(strategy());
        start(strategies.get(strategy()));

        sendWindow1();
        await().atMost(Duration.ofSeconds(30)).until(() -> windowCounts().size() == 2);
        long checkpoint = flink.checkpoint(job);

        sendWindow2();
        await().atMost(Duration.ofSeconds(30)).until(() -> windowCounts().containsKey(at("alice", minutes(5))));

        crashAndRecover();   // back to checkpoint: window 2 is replayed and fires again
        sendWindow3();

        // Alice's and bob's windows fire on different subtasks: wait for the whole table, not one row.
        await().atMost(Duration.ofSeconds(30)).pollDelay(Duration.ofSeconds(1)).untilAsserted(() ->
                assertThat(windowCounts())
                        .as("window_counts after the restore of checkpoint %d (restarts: %d)", checkpoint, rest.restarts(job))
                        .isEqualTo(EXPECTED));
    }
}
