package com.engineeringwithspringboot.datamodeling.sharding;

import java.time.Instant;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * ✅ Shard by a hash of the seller, the key of the main query (a seller's shop). Busy and quiet sellers mix on every
 * shard, so writes spread out, and a seller's listings are all in one place. The price: a query across sellers
 * ("newest listings anywhere") must ask every shard and merge.
 */
@Component("by-seller")
class BySeller implements ShardKey {

    @Override
    public int shardOf(long sellerId, Instant createdAt) {
        return shard(sellerId);
    }

    @Override
    public Set<Integer> shardsOf(long sellerId) {
        return Set.of(shard(sellerId));
    }

    private static int shard(long sellerId) {
        // Mix the bits first: sellers numbered 1, 2, 3... would otherwise just go round the shards in turn.
        return Math.floorMod(Long.hashCode(sellerId * 0x9E3779B97F4A7C15L), Shards.COUNT);
    }
}
