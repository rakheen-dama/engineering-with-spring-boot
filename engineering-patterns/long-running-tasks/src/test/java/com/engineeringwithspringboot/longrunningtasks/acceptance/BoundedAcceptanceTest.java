package com.engineeringwithspringboot.longrunningtasks.acceptance;

class BoundedAcceptanceTest extends AcceptanceContractTest {

    @Override
    protected String strategyKey() {
        return "bounded";
    }
}
