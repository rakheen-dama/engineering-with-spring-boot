package com.engineeringwithspringboot.redis.cache;

import io.lettuce.core.SetArgs;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Duration;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Cache-aside entries with a TTL: {@code SET cache:product:<id> <json> EX 600}. */
@Component
public class ProductCache {

    static final Duration TTL = Duration.ofMinutes(10);

    private final RedisCommands<String, String> redis;

    ProductCache(RedisCommands<String, String> redis) {
        this.redis = redis;
    }

    public static String key(String id) {
        return "cache:product:" + id;
    }

    public void put(String id, String json) {
        redis.set(key(id), json, SetArgs.Builder.ex(TTL));
    }

    public Optional<String> get(String id) {
        return Optional.ofNullable(redis.get(key(id)));
    }
}
