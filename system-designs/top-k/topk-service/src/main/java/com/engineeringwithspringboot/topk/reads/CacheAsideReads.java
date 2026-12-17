package com.engineeringwithspringboot.topk.reads;

import io.lettuce.core.SetArgs;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Duration;
import java.time.InstantSource;
import java.util.List;
import tools.jackson.databind.json.JsonMapper;

/**
 * ❌ Episode 2: the source's "good" option. A read looks in Redis under {@code top-k:{window}:{window start}}; on a
 * miss it asks counter-service for the window's top 1,000 and keeps it for the cache TTL. Two problems. When a
 * window rolls over (10:00: a new hour, a new key) every reader misses at once, and each miss is a computation on
 * every shard. And the answer is kept for the TTL: a late view, or any view for all time, doesn't show until it ends.
 */
final class CacheAsideReads implements Reads {

    private final RedisCommands<String, String> redis;
    private final CounterClient counter;
    private final InstantSource clock;
    private final JsonMapper json;
    private final String prefix;
    private final Duration ttl;
    private final List<CacheMissHook> hooks;

    CacheAsideReads(RedisCommands<String, String> redis, CounterClient counter, InstantSource clock, JsonMapper json,
                    String prefix, Duration ttl, List<CacheMissHook> hooks) {
        this.redis = redis;
        this.counter = counter;
        this.clock = clock;
        this.json = json;
        this.prefix = prefix;
        this.ttl = ttl;
        this.hooks = hooks;
    }

    @Override
    public TopK read(Window window, int k) {
        var key = prefix + "cache:" + window.key + ":" + window.start(clock.instant()).getEpochSecond();
        var cached = redis.get(key);
        if (cached != null) {
            return json.readValue(cached, TopK.class).first(k);
        }
        hooks.forEach(h -> h.afterMiss(key));
        var top = counter.topK(window, 1000);
        redis.set(key, json.writeValueAsString(top), SetArgs.Builder.ex(ttl));
        return top.first(k);
    }
}
