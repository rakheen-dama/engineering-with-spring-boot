package com.engineeringwithspringboot.scalingwrites.burst;

import org.junit.jupiter.api.Tag;

/** Episode 3: every like needs a connection right now, and the pool runs out. */
@Tag("known-broken")
class SplitBurstTest extends BurstContractTest {

    @Override
    protected String strategyKey() {
        return "split";
    }
}
