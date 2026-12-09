package com.engineeringwithspringboot.flink.time;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.flink.FlinkTestSupport;
import com.engineeringwithspringboot.flink.clicks.Click;
import com.engineeringwithspringboot.flink.pipeline.ClickJob;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 3: the job was down; clicks from hours ago wait in Kafka. When it starts, it must count them in
 * the windows in which they happened. Windows are 5 seconds here so a processing-time window closes
 * quickly; the assertions are about which window each click lands in, not about timing.
 */
public abstract class BacklogReplayContractTest extends FlinkTestSupport {

    static final Duration WINDOW = Duration.ofSeconds(5);

    @Autowired Map<String, ClickJob> strategies;

    protected abstract String strategy();

    @Test
    void aReplayedBacklogLandsInTheWindowsItHappenedIn() {
        ctx = newRun(strategy()).withWindow(WINDOW);

        var backlog = new ArrayList<Click>();
        for (int i = 0; i < 4; i++) backlog.add(click("alice", seconds(i)));        // window T0
        for (int i = 0; i < 3; i++) backlog.add(click("alice", seconds(5 + i)));    // window T0+5s
        for (int i = 0; i < 2; i++) backlog.add(click("bob", seconds(10 + i)));     // window T0+10s
        send(backlog);
        tick(seconds(30));    // later clicks: moves event time past every backlog window

        start(strategies.get(strategy()));

        var expected = Map.of(at("alice", seconds(0)), 4L, at("alice", seconds(5)), 3L, at("bob", seconds(10)), 2L);
        await().atMost(Duration.ofSeconds(30)).pollDelay(Duration.ofSeconds(1)).untilAsserted(() ->
                assertThat(windowCounts()).as("window_counts after replaying the backlog").isEqualTo(expected));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(
                rest.min(job, "count per user", "currentInputWatermark"))
                .as("the window operator's watermark (Flink metric), against the backlog's last window end")
                .isGreaterThanOrEqualTo(seconds(15).toEpochMilli()));
    }
}
