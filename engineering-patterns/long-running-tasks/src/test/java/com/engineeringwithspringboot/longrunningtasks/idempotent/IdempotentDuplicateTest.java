package com.engineeringwithspringboot.longrunningtasks.idempotent;

class IdempotentDuplicateTest extends DuplicateContractTest {

    @Override
    protected String strategyKey() {
        return "idempotent";
    }
}
