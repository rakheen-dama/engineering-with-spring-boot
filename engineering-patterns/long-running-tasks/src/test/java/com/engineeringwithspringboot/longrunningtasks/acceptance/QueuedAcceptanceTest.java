package com.engineeringwithspringboot.longrunningtasks.acceptance;

class QueuedAcceptanceTest extends AcceptanceContractTest {

    @Override
    protected String strategyKey() {
        return "queued";
    }
}
