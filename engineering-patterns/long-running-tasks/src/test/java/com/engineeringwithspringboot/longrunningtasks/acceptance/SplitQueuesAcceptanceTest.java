package com.engineeringwithspringboot.longrunningtasks.acceptance;

class SplitQueuesAcceptanceTest extends AcceptanceContractTest {

    @Override
    protected String strategyKey() {
        return "split-queues";
    }
}
