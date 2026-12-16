package com.engineeringwithspringboot.newsaggregator.feed.cache;

import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import java.util.List;

/** Episode 8: which Redis nodes this instance reads from. Writes always go to the primary. */
public interface RedisReads {

    /** A connection to {@code nodes} (the primary first, then its replicas). */
    StatefulRedisConnection<String, String> connect(RedisClient client, List<RedisURI> nodes);
}
