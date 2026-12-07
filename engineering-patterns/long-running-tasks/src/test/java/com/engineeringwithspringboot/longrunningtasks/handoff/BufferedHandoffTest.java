package com.engineeringwithspringboot.longrunningtasks.handoff;

class BufferedHandoffTest extends HandoffContractTest {

    @Override
    protected String strategyKey() {
        return "buffered";
    }
}
