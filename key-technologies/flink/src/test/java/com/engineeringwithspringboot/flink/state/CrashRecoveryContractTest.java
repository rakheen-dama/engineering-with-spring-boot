package com.engineeringwithspringboot.flink.state;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.flink.FlinkTestSupport;
import com.engineeringwithspringboot.flink.clicks.Click;
import com.engineeringwithspringboot.flink.pipeline.ClickJob;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 2: running totals survive losing every TaskManager. The checkpoint is taken by hand
 * between two batches, so the restore point is known: Flink rewinds the source to it and replays.
 */
public abstract class CrashRecoveryContractTest extends FlinkTestSupport {

    @Autowired Map<String, ClickJob> strategies;

    protected abstract String strategy();

    @Test
    void totalsAreExactAfterTheTaskManagersDie() throws Exception {
        newRun(strategy());
        start(strategies.get(strategy()));

        send(clicks("alice", 5, "bob", 3));
        await().atMost(Duration.ofSeconds(30)).until(() -> runningCounts().equals(Map.of("alice", 5L, "bob", 3L)));
        long checkpoint = flink.checkpoint(job);

        send(clicks("alice", 4, "bob", 2));   // after the checkpoint: replayed after the crash
        await().atMost(Duration.ofSeconds(30)).until(() -> runningCounts().equals(Map.of("alice", 9L, "bob", 5L)));

        crashAndRecover();
        send(clicks("alice", 1, "bob", 1));

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(rest.checkpoints(job).at("/latest/restored/id").asLong())
                        .as("the checkpoint Flink restored").isEqualTo(checkpoint));

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(runningCounts())
                .as("running totals after restoring checkpoint %d (Flink reports %d keys in state 'count')",
                        checkpoint, keysInCountState())
                .isEqualTo(Map.of("alice", 10L, "bob", 6L)));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(keysInCountState())
                .as("keys RocksDB holds for state 'count' (Flink metric)").isPositive());
    }

    /** RocksDB's estimate of keys in the operator's "count" state; the metric exists only if the state does. */
    private long keysInCountState() {
        return rest.sum(job, "running count", "running_count.count.rocksdb_estimate-num-keys");
    }

    private static List<Click> clicks(String user1, int n1, String user2, int n2) {
        var clicks = new ArrayList<Click>();
        for (int i = 0; i < n1; i++) clicks.add(click(user1, seconds(i)));
        for (int i = 0; i < n2; i++) clicks.add(click(user2, seconds(i)));
        return clicks;
    }

    private Map<String, Long> runningCounts() {
        var counts = new TreeMap<String, Long>();
        jdbc.sql("select key, clicks from running_counts where run_id = ?").param(ctx.runId())
                .query((rs, n) -> counts.put(rs.getString("key"), rs.getLong("clicks"))).list();
        return counts;
    }
}
