package com.engineeringwithspringboot.longrunningtasks.liveness;

class HeartbeatLivenessTest extends LivenessContractTest {

    @Override
    protected String strategyKey() {
        return "heartbeat";
    }
}
