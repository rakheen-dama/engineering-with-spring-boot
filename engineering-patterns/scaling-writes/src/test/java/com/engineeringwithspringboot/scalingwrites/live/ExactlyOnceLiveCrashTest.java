package com.engineeringwithspringboot.scalingwrites.live;

class ExactlyOnceLiveCrashTest extends LiveCrashContractTest {

    @Override
    protected String strategyKey() {
        return "live-exactly-once";
    }
}
