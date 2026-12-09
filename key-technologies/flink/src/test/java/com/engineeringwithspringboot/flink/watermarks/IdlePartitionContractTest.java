package com.engineeringwithspringboot.flink.watermarks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.flink.FlinkTestSupport;
import com.engineeringwithspringboot.flink.pipeline.ClickJob;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 4: all traffic lands on partition 0; partition 1 stays empty (a quiet region, an unused
 * key range). Windows must still close.
 */
public abstract class IdlePartitionContractTest extends FlinkTestSupport {

    @Autowired Map<String, ClickJob> strategies;

    protected abstract String strategy();

    @Test
    void windowsCloseWhileOnePartitionIsQuiet() {
        newRun(strategy(), 2);
        start(strategies.get(strategy()));

        for (int i = 0; i < 3; i++) sendTo(0, click("alice", minutes(1).plusSeconds(i)));
        for (int i = 0; i < 2; i++) sendTo(0, click("alice", minutes(6).plusSeconds(i)));
        sendTo(0, click(TICK, minutes(20)));   // event time moves on, but only on partition 0

        await().atMost(Duration.ofSeconds(30)).pollDelay(Duration.ofSeconds(1)).untilAsserted(() ->
                assertThat(windowCounts())
                        .as("window_counts (Flink reports the window operator's watermark at %d)",
                                rest.min(job, "count per user", "currentInputWatermark"))
                        .isEqualTo(Map.of(at("alice", minutes(0)), 3L, at("alice", minutes(5)), 2L)));
    }
}
