package com.engineeringwithspringboot.flink.time;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class ProcessingTimeTest extends BacklogReplayContractTest {

    @Override
    protected String strategy() {
        return "processing-time";
    }
}
