package com.engineeringwithspringboot.scalingreads.hotkey;

import com.engineeringwithspringboot.scalingreads.HotKeyContractTest;
import org.junit.jupiter.api.BeforeEach;

class FanoutCacheStrategyTest extends HotKeyContractTest {

    @Override
    protected String strategy() {
        return "fanout";
    }

    @Override
    protected int minDistinctKeys() {
        return FanoutCacheStrategy.REPLICAS;
    }

    @BeforeEach
    void flushCache() {
        redis.getConnectionFactory().getConnection().serverCommands().flushAll();
        readMetrics.reset();
    }
}
