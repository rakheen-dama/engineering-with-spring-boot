package com.engineeringwithspringboot.scalingwrites.sharding;

import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Episode 6, the fix: shard by a hash of the author. Many users, none of them huge, so writes
 * spread evenly; and all of a user's posts sit together, so their timeline is one shard.
 *
 * <p>What it does not fix: one user who posts far more than everyone else. That needs a rate
 * limit or a queue in front of them, not a different key.
 */
@Component("by-user")
public class ByUserPlacement implements PlacementStrategy {

    @Override
    public int shardFor(long postId, User author, int shards) {
        return Slots.ofUser(author.id()) % shards;
    }

    @Override
    public List<Integer> shardsHolding(User user, int shards) {
        return List.of(Slots.ofUser(user.id()) % shards);
    }
}
