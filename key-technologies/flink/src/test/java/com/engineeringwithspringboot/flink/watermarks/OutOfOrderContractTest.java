package com.engineeringwithspringboot.flink.watermarks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.flink.FlinkTestSupport;
import com.engineeringwithspringboot.flink.pipeline.ClickJob;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Episode 4: clicks around a window boundary arrive a few seconds out of order. All must count. */
public abstract class OutOfOrderContractTest extends FlinkTestSupport {

    @Autowired Map<String, ClickJob> strategies;

    protected abstract String strategy();

    @Test
    void clicksAFewSecondsOutOfOrderAreCounted() {
        newRun(strategy());
        start(strategies.get(strategy()));

        // 10:04:50 then 10:05:02; wait until Flink has turned them into a watermark.
        send(click("alice", seconds(290)), click("alice", seconds(302)));
        tick(seconds(302));
        awaitWatermarkAfter(seconds(302));

        // The rest of the burst, a few seconds out of order around 10:05.
        send(click("alice", seconds(295)), click("alice", seconds(301)), click("alice", seconds(298)),
                click("alice", seconds(305)), click("alice", seconds(299)));
        tick(minutes(10).plusSeconds(11));   // closes both windows

        await().atMost(Duration.ofSeconds(30)).pollDelay(Duration.ofSeconds(1)).untilAsserted(() ->
                assertThat(windowCounts())
                        .as("window_counts (Flink dropped %d late records)", lateRecordsDropped())
                        .isEqualTo(Map.of(at("alice", minutes(0)), 4L, at("alice", minutes(5)), 3L)));
        assertThat(rest.metricNames(job, "count per user"))
                .as("the window operator reports the metric (else 0 below would prove nothing)")
                .contains("count_per_user.numLateRecordsDropped");
        assertThat(lateRecordsDropped()).as("numLateRecordsDropped (Flink metric)").isZero();
    }
}
