package com.engineeringwithspringboot.scalingreads.stampede;

import com.engineeringwithspringboot.scalingreads.StampedeContractTest;
import org.junit.jupiter.api.BeforeEach;

class CoalescedCacheStrategyTest extends StampedeContractTest {

    @Override
    protected String strategy() {
        return "coalesced";
    }

    @Override
    protected int maxDbReadsOnStampede() {
        return 1;
    }

    @BeforeEach
    void flushCache() {
        redis.getConnectionFactory().getConnection().serverCommands().flushAll();
    }
}
