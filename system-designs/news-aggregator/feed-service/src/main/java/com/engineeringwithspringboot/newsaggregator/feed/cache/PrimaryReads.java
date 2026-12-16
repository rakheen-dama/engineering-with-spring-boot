package com.engineeringwithspringboot.newsaggregator.feed.cache;

import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.codec.StringCodec;
import java.util.List;

/**
 * ❌ Episode 8. One connection, to the primary, for everything. Every feed read of every instance lands on one
 * Redis process, however many instances are added in front of it; and when the primary is gone, so is the feed,
 * though two replicas hold a copy of every key.
 */
class PrimaryReads implements RedisReads {

    @Override
    public StatefulRedisConnection<String, String> connect(RedisClient client, List<RedisURI> nodes) {
        return client.connect(StringCodec.UTF8, nodes.getFirst());
    }
}
