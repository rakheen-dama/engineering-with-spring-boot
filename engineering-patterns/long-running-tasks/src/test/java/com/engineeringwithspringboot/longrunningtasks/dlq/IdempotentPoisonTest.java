package com.engineeringwithspringboot.longrunningtasks.dlq;

class IdempotentPoisonTest extends PoisonContractTest {

    @Override
    protected String strategyKey() {
        return "idempotent";
    }
}
