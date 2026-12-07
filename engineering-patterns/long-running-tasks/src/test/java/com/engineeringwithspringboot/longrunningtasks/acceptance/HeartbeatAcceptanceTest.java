package com.engineeringwithspringboot.longrunningtasks.acceptance;

class HeartbeatAcceptanceTest extends AcceptanceContractTest {

    @Override
    protected String strategyKey() {
        return "heartbeat";
    }
}
