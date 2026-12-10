package com.engineeringwithspringboot.datamodeling.sharding;

import java.time.Instant;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * ❌ One shard per quarter of 2026, by when the listing was created. Looks tidy, and old quarters are easy to
 * archive. But every new listing lands in the current quarter, so one shard takes all of today's writes while
 * three sit idle. And a seller's listings span every quarter, so their shop asks every shard.
 */
@Component("by-time")
class ByTime implements ShardKey {

    private static final Instant[] STARTS = {
            Instant.parse("2026-04-01T00:00:00Z"), Instant.parse("2026-07-01T00:00:00Z"),
            Instant.parse("2026-10-01T00:00:00Z")};

    @Override
    public int shardOf(long sellerId, Instant createdAt) {
        int shard = 0;
        for (var start : STARTS) if (!createdAt.isBefore(start)) shard++;
        return shard;
    }

    @Override
    public Set<Integer> shardsOf(long sellerId) {
        return Set.of(0, 1, 2, 3);
    }
}
