package com.engineeringwithspringboot.flink.sessions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.flink.FlinkTestSupport;
import com.engineeringwithspringboot.flink.clicks.Click;
import com.engineeringwithspringboot.flink.pipeline.ClickJob;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 5b: clicks per visit, where a visit ends after 10 minutes without a click. Alice browses
 * 10:25-10:35 (6 clicks) and comes back at 10:50 (2); Bob at 10:05-10:09 (2) and at 10:40 (1).
 */
public abstract class SessionContractTest extends FlinkTestSupport {

    @Autowired Map<String, ClickJob> strategies;

    protected abstract String strategy();

    @Test
    void eachVisitIsCountedAsOneSession() {
        newRun(strategy());
        start(strategies.get(strategy()));

        var clicks = new ArrayList<Click>();
        for (int m = 25; m <= 35; m += 2) clicks.add(click("alice", minutes(m)));
        clicks.add(click("alice", minutes(50)));
        clicks.add(click("alice", minutes(52)));
        clicks.add(click("bob", minutes(5)));
        clicks.add(click("bob", minutes(9)));
        clicks.add(click("bob", minutes(40)));
        clicks.sort(Comparator.comparingLong(Click::eventTime));   // each partition in event-time order
        send(clicks);
        tick(minutes(62).plusSeconds(11));   // past alice's last session end (10:52 + 10 min) and the bound

        var expected = Map.of(
                at("alice", minutes(25)), 6L, at("alice", minutes(50)), 2L,
                at("bob", minutes(5)), 2L, at("bob", minutes(40)), 1L);
        await().atMost(Duration.ofSeconds(30)).pollDelay(Duration.ofSeconds(1)).untilAsserted(() ->
                assertThat(windowCounts()).as("clicks per session (key@session start)").isEqualTo(expected));
        assertThat(sessionEnd("alice", minutes(25)))
                .as("alice's first session ends a gap (10 min) after her last click, 10:35")
                .isEqualTo(minutes(45));
    }

    private java.time.Instant sessionEnd(String user, java.time.Instant start) {
        return jdbc.sql("select window_end from window_counts where run_id = ? and key = ? and window_start = ?")
                .param(ctx.runId()).param(user).param(java.sql.Timestamp.from(start))
                .query((rs, n) -> rs.getTimestamp("window_end").toInstant()).single();
    }
}
