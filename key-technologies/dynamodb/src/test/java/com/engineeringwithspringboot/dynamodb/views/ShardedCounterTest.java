package com.engineeringwithspringboot.dynamodb.views;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class ShardedCounterTest extends ViewCounterContractTest {

    @Override
    protected String strategy() {
        return "sharded-counter";
    }

    /** The trade-off, not a contract: the count now reads one small item per shard. */
    @Test
    void readingTheCountCostsHalfAUnitPerShard() {
        var video = "video-" + UUID.randomUUID();
        for (int i = 0; i < 200; i++) counter().view(video);

        var count = counter().count(video);

        assertThat(count.value()).isEqualTo(200);
        assertThat(count.capacity()).as("read units for the count, %d shards read", count.scanned())
                .isEqualTo(count.scanned() * 0.5);
    }
}
