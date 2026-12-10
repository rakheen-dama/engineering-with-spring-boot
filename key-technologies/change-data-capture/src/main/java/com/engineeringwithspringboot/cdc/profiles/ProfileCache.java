package com.engineeringwithspringboot.cdc.profiles;

import java.time.Duration;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Episode 7: profiles served from Redis (cache-aside: read the cache, on a miss read Postgres and fill it).
 * The strategies differ only in how a cached profile stops being served after a rename.
 */
public abstract class ProfileCache {

    protected final Profiles profiles;
    protected final StringRedisTemplate redis;

    protected ProfileCache(Profiles profiles, StringRedisTemplate redis) {
        this.profiles = profiles;
        this.redis = redis;
    }

    public abstract String name();

    public abstract void rename(long id, String displayName);

    /** How long an entry may live without an invalidation; null for "until invalidated". */
    protected Duration ttl() {
        return null;
    }

    public String displayName(long id) {
        var cached = redis.opsForValue().get(key(id));
        if (cached != null) return cached;
        var fresh = profiles.displayName(id);
        if (ttl() == null) redis.opsForValue().set(key(id), fresh);
        else redis.opsForValue().set(key(id), fresh, ttl());
        return fresh;
    }

    protected String key(long id) {
        return "profile:" + name() + ":" + id;
    }
}
