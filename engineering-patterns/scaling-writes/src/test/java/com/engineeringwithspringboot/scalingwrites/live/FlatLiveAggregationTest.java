package com.engineeringwithspringboot.scalingwrites.live;

import org.junit.jupiter.api.Tag;

/** Episode 9: every like is a message for the one root to read. */
@Tag("known-broken")
class FlatLiveAggregationTest extends LiveAggregationContractTest {

    @Override
    protected String strategyKey() {
        return "live-flat";
    }
}
