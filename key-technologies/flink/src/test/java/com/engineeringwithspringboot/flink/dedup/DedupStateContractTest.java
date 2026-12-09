package com.engineeringwithspringboot.flink.dedup;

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
 * Episode 6: an hour of clicks (6,000, one every 0.6 s of event time), every tenth one delivered
 * twice. Duplicates must not count, and the dedup state must hold only the recent past.
 */
public abstract class DedupStateContractTest extends FlinkTestSupport {

    static final int CLICKS = 6_000;

    @Autowired Map<String, ClickJob> strategies;

    protected abstract String strategy();

    @Test
    void duplicatesAreDroppedAndOldIdsAreForgotten() {
        newRun(strategy());
        start(strategies.get(strategy()));

        // Ten minutes of event time at a time, with a checkpoint after each, as a running job would:
        // a checkpoint flushes RocksDB's memtable to SST files, which is what its key estimate reads.
        for (int chunk = 0; chunk < 6; chunk++) {
            var clicks = new ArrayList<Click>();
            for (int i = chunk * 1_000; i < (chunk + 1) * 1_000; i++) {
                var click = click("user-" + (i % 20), T0.plusMillis(i * 600L));
                clicks.add(click);
                if (i % 10 == 0) clicks.add(click);   // the producer's retry: same click id
            }
            send(clicks);
            await().atMost(Duration.ofSeconds(60)).untilAsserted(() ->
                    assertThat(rest.sum(job, "dedup", "numRecordsIn")).as("records into the dedup vertex (Flink metric)")
                            .isEqualTo(produced));
            flink.checkpoint(job);
        }
        tick(minutes(60).plusSeconds(11));            // closes every window of the hour

        await().atMost(Duration.ofSeconds(60)).untilAsserted(() ->
                assertThat(totalCounted()).as("clicks counted, duplicates excluded").isEqualTo(CLICKS));
        flink.checkpoint(job);
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(idsInState())
                .as("click ids RocksDB holds in state 'seen' (Flink metric), of %d seen", CLICKS)
                .isPositive().isLessThan(CLICKS / 3));
    }

    /** RocksDB's estimate of keys in the dedup operator's "seen" state, summed over subtasks. */
    private long idsInState() {
        return rest.sum(job, "dedup", "dedup.seen.rocksdb_estimate-num-keys");
    }
}
