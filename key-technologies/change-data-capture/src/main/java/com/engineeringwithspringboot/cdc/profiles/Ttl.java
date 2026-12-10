package com.engineeringwithspringboot.cdc.profiles;

import com.engineeringwithspringboot.cdc.CdcProperties;
import java.time.Duration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * ⚖️ No invalidation at all: every entry expires after {@code cdc.cache-ttl}. A rename shows up within one TTL,
 * for everyone, including the user who made it. Fine for a profile shown to others; not for "I just saved this".
 */
@Component("ttl")
class Ttl extends ProfileCache {

    private final Duration ttl;

    Ttl(Profiles profiles, StringRedisTemplate redis, CdcProperties properties) {
        super(profiles, redis);
        this.ttl = properties.cacheTtl();
    }

    @Override
    public String name() {
        return "ttl";
    }

    @Override
    protected Duration ttl() {
        return ttl;
    }

    @Override
    public void rename(long id, String displayName) {
        profiles.rename(id, displayName);
    }
}
