package com.engineeringwithspringboot.flink.sinks;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class IncrementSinkTest extends PostgresReplayContractTest {

    @Override
    protected String strategy() {
        return "increment-sink";
    }
}
