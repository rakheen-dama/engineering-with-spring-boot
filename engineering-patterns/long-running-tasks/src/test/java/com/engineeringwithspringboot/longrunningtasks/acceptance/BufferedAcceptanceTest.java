package com.engineeringwithspringboot.longrunningtasks.acceptance;

class BufferedAcceptanceTest extends AcceptanceContractTest {

    @Override
    protected String strategyKey() {
        return "buffered";
    }
}
