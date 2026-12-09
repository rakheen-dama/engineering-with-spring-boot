package com.engineeringwithspringboot.flink.watermarks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.flink.FlinkTestSupport;
import com.engineeringwithspringboot.flink.pipeline.ClickJob;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 4: stragglers that arrive after their window closed. None may vanish: each one is either
 * counted (it was late by less than the allowed lateness) or recorded in late_clicks.
 */
public abstract class StragglerContractTest extends FlinkTestSupport {

    @Autowired Map<String, ClickJob> strategies;

    protected abstract String strategy();

    @Test
    void noStragglerIsSilentlyDropped() {
        newRun(strategy());
        start(strategies.get(strategy()));

        send(click("alice", seconds(100)), click("alice", seconds(200)));
        tick(seconds(311));                 // watermark 10:05:01: the 10:00 window fires
        await().atMost(Duration.ofSeconds(30)).until(() -> windowCounts().equals(Map.of(at("alice", minutes(0)), 2L)));

        send(click("alice", seconds(250))); // 1 s after the window closed
        tick(seconds(400));                 // watermark 10:06:30: past the window plus one minute
        awaitWatermarkAfter(seconds(400));

        var straggler = click("alice", seconds(260));
        send(straggler);                    // 90 s after the window closed

        await().atMost(Duration.ofSeconds(30)).pollDelay(Duration.ofSeconds(1)).untilAsserted(() -> {
            assertThat(windowCounts()).as("window_counts (Flink dropped %d late records)", lateRecordsDropped())
                    .isEqualTo(Map.of(at("alice", minutes(0)), 3L));
            assertThat(lateClicks()).as("late_clicks (Flink dropped %d late records)", lateRecordsDropped())
                    .containsExactly(straggler.clickId());
        });
    }

    private List<String> lateClicks() {
        return jdbc.sql("select click_id from late_clicks where run_id = ?").param(ctx.runId())
                .query(String.class).list();
    }
}
