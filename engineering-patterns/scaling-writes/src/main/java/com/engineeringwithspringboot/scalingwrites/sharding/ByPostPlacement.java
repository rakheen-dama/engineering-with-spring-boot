package com.engineeringwithspringboot.scalingwrites.sharding;

import java.util.List;
import java.util.stream.IntStream;
import org.springframework.stereotype.Component;

/**
 * Episode 6, broken in a different way: shard by a hash of the post id. Writes spread almost
 * perfectly, but one user's posts end up everywhere, so "show me this user's posts" has to ask
 * every shard (scatter-gather), and its cost grows with the number of shards.
 */
@Component("by-post")
public class ByPostPlacement implements PlacementStrategy {

    @Override
    public int shardFor(long postId, User author, int shards) {
        return Slots.of("post:" + postId) % shards;
    }

    @Override
    public List<Integer> shardsHolding(User user, int shards) {
        return IntStream.range(0, shards).boxed().toList();
    }
}
