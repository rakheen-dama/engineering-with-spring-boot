package com.engineeringwithspringboot.redis.cache;

import io.lettuce.core.api.sync.RedisCommands;

/**
 * Episode 2: what Redis does when a cache fills its memory. A TTL removes stale entries, not memory
 * pressure: when {@code used_memory} reaches {@code maxmemory}, {@code maxmemory-policy} decides.
 * The strategy is one line of server configuration, which is the point.
 */
public interface EvictionPolicy {

    /** The {@code maxmemory-policy} value; the bean name is the same string. */
    String policy();

    default void applyTo(RedisCommands<String, String> redis) {
        redis.configSet("maxmemory-policy", policy());
    }
}
