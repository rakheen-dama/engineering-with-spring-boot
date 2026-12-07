package com.engineeringwithspringboot.scalingwrites.live;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.scalingwrites.Race;
import com.engineeringwithspringboot.scalingwrites.ScalingWritesIntegrationTest;
import com.engineeringwithspringboot.scalingwrites.support.CrashSwitch;
import com.engineeringwithspringboot.scalingwrites.support.CrashSwitch.Moment;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 9b. A write processor dies right after sending a window of deltas to the root, before
 * it records that it consumed that window. The window is delivered to it again. The totals in
 * Postgres must still be exact: each like counted once, not once per delivery.
 */
@ScalingWritesIntegrationTest
public abstract class LiveCrashContractTest {

    static final int COMMENTS = 10;
    static final int LIKES = 2_000;

    @Autowired
    Map<String, LiveLikesStrategy> strategies;

    @Autowired
    CrashSwitch crashes;

    @Autowired
    JdbcClient jdbc;

    protected abstract String strategyKey();

    @Test
    void aProcessorThatDiesAfterSending_doesNotCountTheWindowTwice() throws Exception {
        var strategy = strategies.get(strategyKey());
        long base = System.currentTimeMillis() * 1_000 + 500;
        var expected = new HashMap<Long, Long>();
        for (int i = 0; i < LIKES; i++) expected.merge(base + i % COMMENTS, 1L, Long::sum);

        crashes.arm(strategyKey(), Moment.AFTER_SEND);
        var outcomes = Race.run(LIKES, i -> {
            strategy.like(base + i % COMMENTS);
            return true;
        });
        assertThat(Race.failures(outcomes)).as("likes rejected").isZero();
        await().atMost(Duration.ofSeconds(30)).alias("a write processor crashed")
                .until(() -> !crashes.isArmed(strategyKey(), Moment.AFTER_SEND));

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(total(expected.keySet().stream().toList())).as("likes counted at the root").isGreaterThanOrEqualTo(LIKES));
        await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(stored(expected.keySet().stream().toList())).as("totals in Postgres after the crash").isEqualTo(expected));
    }

    private long total(List<Long> comments) {
        return stored(comments).values().stream().mapToLong(Long::longValue).sum();
    }

    private Map<Long, Long> stored(List<Long> comments) {
        var stored = new HashMap<Long, Long>();
        jdbc.sql("SELECT comment_id, like_count FROM live_comment_likes WHERE comment_id = ANY(?)")
                .param(comments.toArray(Long[]::new))
                .query((rs, _) -> stored.put(rs.getLong(1), rs.getLong(2))).list();
        return stored;
    }
}
