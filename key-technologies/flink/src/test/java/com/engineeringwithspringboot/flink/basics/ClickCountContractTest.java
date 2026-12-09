package com.engineeringwithspringboot.flink.basics;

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

/** Episode 1: a running dataflow graph that counts clicks per user per 5-minute window. */
public abstract class ClickCountContractTest extends FlinkTestSupport {

    @Autowired Map<String, ClickJob> strategies;

    protected abstract String strategy();

    @Test
    void countsEveryClickInTheWindowItHappenedIn() {
        newRun(strategy());
        start(strategies.get(strategy()));

        var clicks = new ArrayList<Click>();
        for (int i = 0; i < 3; i++) clicks.add(click("alice", minutes(1).plusSeconds(i)));
        for (int i = 0; i < 2; i++) clicks.add(click("alice", minutes(6).plusSeconds(i)));
        clicks.add(click("bob", minutes(4)));
        for (int i = 0; i < 4; i++) clicks.add(click("bob", minutes(12).plusSeconds(i)));
        for (int i = 0; i < 5; i++) clicks.add(click("carol", minutes(9).plusSeconds(i)));
        // In event-time order: bob and carol may share a partition, and carol's 10:09 clicks sent after
        // bob's 10:12 ones would be minutes behind a watermark that has already closed 10:05-10:10.
        clicks.sort(java.util.Comparator.comparingLong(Click::eventTime));
        send(clicks);
        tick(minutes(15).plusSeconds(11));   // past the last window's end plus the 10 s bound

        var expected = Map.of(
                at("alice", minutes(0)), 3L, at("alice", minutes(5)), 2L,
                at("bob", minutes(0)), 1L, at("bob", minutes(10)), 4L,
                at("carol", minutes(5)), 5L);
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(windowCounts()).as("window_counts for run %s", ctx.runId()).isEqualTo(expected));

        // Flink's own view: the source, a shuffle by key, then the window chained to the sink.
        var vertices = rest.job(job).get("vertices").valueStream().map(v -> v.get("name").asString()).toList();
        assertThat(vertices).as("job graph vertices").anyMatch(n -> n.startsWith("Source: clicks"))
                .anyMatch(n -> n.contains("count per user") && n.contains("postgres"));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(rest.sum(job, "count per user", "numRecordsIn"))
                        .as("records the window vertex received (clicks + ticks), vertices %s", vertices)
                        .isEqualTo(produced));
    }
}
