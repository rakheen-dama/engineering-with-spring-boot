package com.engineeringwithspringboot.datamodeling.sharding;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class ByTimeTest extends ShardKeyContractTest {

    @Override
    protected String strategy() {
        return "by-time";
    }
}
