package com.engineeringwithspringboot.longrunningtasks.handoff;

class QueuedHandoffTest extends HandoffContractTest {

    @Override
    protected String strategyKey() {
        return "queued";
    }
}
