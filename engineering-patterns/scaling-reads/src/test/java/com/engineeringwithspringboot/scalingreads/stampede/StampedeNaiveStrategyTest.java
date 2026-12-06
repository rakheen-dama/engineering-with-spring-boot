package com.engineeringwithspringboot.scalingreads.stampede;

import com.engineeringwithspringboot.scalingreads.StampedeContractTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class StampedeNaiveStrategyTest extends StampedeContractTest {

    @Override
    protected String strategy() {
        return "stampede-naive";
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
