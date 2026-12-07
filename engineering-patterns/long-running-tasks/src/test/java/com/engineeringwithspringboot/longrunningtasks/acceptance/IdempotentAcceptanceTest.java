package com.engineeringwithspringboot.longrunningtasks.acceptance;

class IdempotentAcceptanceTest extends AcceptanceContractTest {

    @Override
    protected String strategyKey() {
        return "idempotent";
    }
}
