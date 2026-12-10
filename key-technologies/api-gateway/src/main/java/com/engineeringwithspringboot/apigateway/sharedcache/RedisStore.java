package com.engineeringwithspringboot.apigateway.sharedcache;

import com.engineeringwithspringboot.apigateway.backend.Json;
import io.lettuce.core.SetArgs;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Duration;
import java.util.Optional;

/**
 * Responses in Redis, one key per response, read and written by every gateway instance: one fetch warms
 * them all, and one {@code DEL} invalidates them all.
 */
final class RedisStore implements CacheStore {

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
}
