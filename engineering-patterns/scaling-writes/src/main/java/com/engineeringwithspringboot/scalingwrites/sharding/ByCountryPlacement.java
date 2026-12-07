package com.engineeringwithspringboot.scalingwrites.sharding;

import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Episode 6, broken: shard by the author's country. Reads are tidy (one shard per user), but
 * countries are wildly different sizes, so a few shards take most of the writes.
 */
@Component("by-country")
public class ByCountryPlacement implements PlacementStrategy {

    @Override
    public int shardFor(long postId, User author, int shards) {
        return shardOf(author.country(), shards);
    }

    @Override
    public List<Integer> shardsHolding(User user, int shards) {
        return List.of(shardOf(user.country(), shards));
    }

    private static int shardOf(String country, int shards) {
        return Slots.of("country:" + country) % shards;
    }
}
