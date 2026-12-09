package com.engineeringwithspringboot.flink.time;

class EventTimeTest extends BacklogReplayContractTest {

    @Override
    protected String strategy() {
        return "event-time";
    }
}
