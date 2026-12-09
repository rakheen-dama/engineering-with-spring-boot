package com.engineeringwithspringboot.flink.watermarks;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class BoundedIdlePartitionTest extends IdlePartitionContractTest {

    @Override
    protected String strategy() {
        return "bounded";
    }
}
