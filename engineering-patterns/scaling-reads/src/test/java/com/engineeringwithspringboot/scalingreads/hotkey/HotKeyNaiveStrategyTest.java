package com.engineeringwithspringboot.scalingreads.hotkey;

import com.engineeringwithspringboot.scalingreads.HotKeyContractTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class HotKeyNaiveStrategyTest extends HotKeyContractTest {

    @Override
    protected String strategy() {
        return "hotkey-naive";
    }

    @Override
    protected int minDistinctKeys() {
        return 2;
    }

    @BeforeEach
    void flushCache() {
        redis.getConnectionFactory().getConnection().serverCommands().flushAll();
        readMetrics.reset();
    }
}
