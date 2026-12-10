package com.engineeringwithspringboot.apigateway.sharedcache;

import com.engineeringwithspringboot.apigateway.backend.Json;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.SetArgs;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Duration;
import java.util.Optional;

/**
 * Responses in Redis, one key per response, read and written by every gateway instance: one fetch warms
 * them all, and one {@code DEL} invalidates them all. For episode 9b it also keeps a write generation per
 * key ({@code gen:<key>}, an {@code INCR} counter that never expires: one small key per item ever written).
 */
final class RedisStore implements CacheStore {

    /** KEYS[1] the cache key, KEYS[2] its generation; ARGV: expected generation, value, TTL in ms. */
    private static final String SET_IF_GENERATION = """
            #!lua
            local current = redis.call('GET', KEYS[2]) or '0'
            if current ~= ARGV[1] then return 0 end
            redis.call('SET', KEYS[1], ARGV[2], 'PX', ARGV[3])
            return 1
            """;

    private final RedisCommands<String, String> redis;

    RedisStore(RedisCommands<String, String> redis) {
        this.redis = redis;
    }

    @Override
    public Optional<Cached> get(String key) {
        return Optional.ofNullable(redis.get(key)).map(json -> Json.MAPPER.readValue(json, Cached.class));
    }

    @Override
    public void put(String key, Cached response, Duration ttl) {
        redis.set(key, Json.write(response), SetArgs.Builder.px(ttl));
    }

    @Override
    public void evict(String key) {
        redis.del(key);
    }

    @Override
    public long generation(String key) {
        var generation = redis.get(generationKey(key));
        return generation == null ? 0 : Long.parseLong(generation);
    }

    @Override
    public boolean putIfGeneration(String key, Cached response, Duration ttl, long generation) {
        Long stored = redis.eval(SET_IF_GENERATION, ScriptOutputType.INTEGER, new String[] {key, generationKey(key)},
                Long.toString(generation), Json.write(response), Long.toString(ttl.toMillis()));
        return stored == 1;
    }

    @Override
    public void bumpGeneration(String key) {
        redis.incr(generationKey(key));
    }

    private static String generationKey(String key) {
        return "gen:" + key;
    }
}
