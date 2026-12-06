package com.engineeringwithspringboot.scalingreads.cache;

import com.engineeringwithspringboot.scalingreads.FreshnessContractTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

@Tag("known-broken")
class StaleCacheStrategyTest extends FreshnessContractTest {

    @Autowired
    StringRedisTemplate redis;

    @Override
    protected String strategy() {
        return "stale-cache";
    }

    @BeforeEach
    void primeCache() {
        redis.getConnectionFactory().getConnection().serverCommands().flushAll();
        strategy(strategy()).getProduct(productId);
    }
}
