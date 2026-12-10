package com.engineeringwithspringboot.apigateway.sharedcache;

import java.time.Duration;
import java.util.Optional;

/** Where {@link ResponseCaching} keeps responses: this gateway's memory, or Redis shared by every gateway. */
interface CacheStore {

    Optional<Cached> get(String key);

    void put(String key, Cached response, Duration ttl);

    void evict(String key);

    // Episode 9b: a counter per key that every successful write bumps. A fill is stored only if the counter
    // has not moved since the reader looked at it before fetching. Only the Redis store keeps one.

    default long generation(String key) {
        throw new UnsupportedOperationException("no write generations in " + getClass().getSimpleName());
    }

    /** Stores {@code response} only if the key's generation is still {@code generation}; atomic. */
    default boolean putIfGeneration(String key, Cached response, Duration ttl, long generation) {
        throw new UnsupportedOperationException("no write generations in " + getClass().getSimpleName());
    }

    default void bumpGeneration(String key) {
        throw new UnsupportedOperationException("no write generations in " + getClass().getSimpleName());
    }
}
