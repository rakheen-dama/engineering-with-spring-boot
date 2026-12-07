package com.engineeringwithspringboot.longrunningtasks.liveness;

class IdempotentLivenessTest extends LivenessContractTest {

    @Override
    protected String strategyKey() {
        return "idempotent";
    }
}
