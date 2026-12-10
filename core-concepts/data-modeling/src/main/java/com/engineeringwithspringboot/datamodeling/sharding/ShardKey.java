package com.engineeringwithspringboot.datamodeling.sharding;

import java.time.Instant;
import java.util.Set;

/** Episode 6: which shard a listing lives on, and which shards might hold a given seller's listings. */
public interface ShardKey {

    int shardOf(long sellerId, Instant createdAt);

    Set<Integer> shardsOf(long sellerId);
}
