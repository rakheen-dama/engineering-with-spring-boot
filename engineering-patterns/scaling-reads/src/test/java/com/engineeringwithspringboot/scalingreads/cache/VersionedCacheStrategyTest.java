package com.engineeringwithspringboot.scalingreads.cache;

import com.engineeringwithspringboot.scalingreads.FreshnessContractTest;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

class VersionedCacheStrategyTest extends FreshnessContractTest {

    @Autowired
    StringRedisTemplate redis;

    @Override
    protected String strategy() {
        return "versioned-cache";
    }

    @BeforeEach
    void flushCache() {
        redis.getConnectionFactory().getConnection().serverCommands().flushAll();
    }
}
