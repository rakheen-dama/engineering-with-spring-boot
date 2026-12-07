package com.engineeringwithspringboot.scalingwrites.burst;

class QueuedBurstTest extends BurstContractTest {

    @Override
    protected String strategyKey() {
        return "queued";
    }
}
