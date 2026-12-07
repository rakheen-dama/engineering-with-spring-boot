package com.engineeringwithspringboot.longrunningtasks.idempotent;

class BoundedDuplicateTest extends DuplicateContractTest {

    @Override
    protected String strategyKey() {
        return "bounded";
    }
}
