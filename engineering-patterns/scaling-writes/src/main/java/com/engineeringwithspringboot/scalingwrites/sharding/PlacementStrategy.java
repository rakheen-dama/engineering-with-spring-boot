package com.engineeringwithspringboot.scalingwrites.sharding;

import java.util.List;

/**
 * Episode 6: which shard a post lives on. Implementations are beans named by their URL key
 * ({@code ?placement=by-user}). The choice decides two things at once: how evenly writes spread,
 * and how many shards a read has to ask.
 */
public interface PlacementStrategy {

    /** The shard a new post is written to. */
    int shardFor(long postId, User author, int shards);

    /** The shards that may hold this user's posts: every one of them must be asked. */
    List<Integer> shardsHolding(User user, int shards);
}
