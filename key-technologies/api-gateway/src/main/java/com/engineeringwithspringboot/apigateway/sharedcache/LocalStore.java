package com.engineeringwithspringboot.apigateway.sharedcache;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.time.Duration;
import java.util.Optional;

/** A Caffeine cache in this gateway's heap, like Spring Cloud Gateway's own {@code localResponseCache}. */
final class LocalStore implements CacheStore {

    private final Cache<String, Cached> cache;

    LocalStore(Duration ttl) {
        this.cache = Caffeine.newBuilder().expireAfterWrite(ttl).maximumSize(10_000).build();
    }

    @Override
    public Optional<Cached> get(String key) {
        return Optional.ofNullable(cache.getIfPresent(key));
    }

    @Override
    public void put(String key, Cached response, Duration ttl) {
        cache.put(key, response);
    }

    @Override
    public void evict(String key) {
        cache.invalidate(key);
    }
}
