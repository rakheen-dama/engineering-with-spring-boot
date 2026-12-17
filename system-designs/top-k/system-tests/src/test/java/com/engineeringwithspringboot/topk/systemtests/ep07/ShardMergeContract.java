package com.engineeringwithspringboot.topk.systemtests.ep07;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.topk.systemtests.support.Partitions;
import com.engineeringwithspringboot.topk.systemtests.support.Service;
import com.engineeringwithspringboot.topk.systemtests.support.SystemTest;
import com.engineeringwithspringboot.topk.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.topk.systemtests.support.View;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Episode 7: four shards, partition p counted on shard p, and each window's top K merged from the shards' top K
 * lists. The source notes the merge is exact; it is, when every video's views are on one shard. The views here are
 * built against Kafka's partitioner: video {@code v-everywhere} has 10 views on each of the four partitions when
 * keyed by viewer (40 in all), and each partition also has three videos with 11 views from that partition's
 * viewers. The true top 3 starts with {@code v-everywhere}.
 */
abstract class ShardMergeContract extends SystemTest {

    static final int SHARDS = 4;
    static final int K = 3;

    /** ingest.key */
    abstract String key();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.shards(SHARDS)
                .set(Service.INGEST, "ingest.key", key())
                .set(Service.TOPK, "topk.reads", "on-demand");
    }

    @Override
    protected Instant start() {
        return Instant.parse("2026-12-01T10:10:00Z");
    }

    @Test
    void theMergedTopKIsTheGlobalTopK() {
        var at = Instant.parse("2026-12-01T09:30:00Z");
        var views = new ArrayList<View>();
        for (int p = 0; p < SHARDS; p++) {
            for (int i = 0; i < 10; i++) {
                views.add(new View("v-everywhere", Partitions.keyIn("viewer-e" + p + "-" + i, p, SHARDS), at));
            }
            for (int j = 0; j < K; j++) {
                for (int i = 0; i < 11; i++) {
                    views.add(new View("v-local-" + p + "-" + j, Partitions.keyIn("viewer-l" + p + j + i, p, SHARDS),
                            at));
                }
            }
        }
        send(views);
        counter.awaitApplied();

        var now = clock.instant();
        assertThat(truth.top("hour", now, K).getFirst().videoId()).isEqualTo("v-everywhere");
        for (var window : List.of("hour", "day", "all-time")) {
            assertThat(api.top(window, K)).as(window).isEqualTo(truth.top(window, now, K));
        }
    }
}
