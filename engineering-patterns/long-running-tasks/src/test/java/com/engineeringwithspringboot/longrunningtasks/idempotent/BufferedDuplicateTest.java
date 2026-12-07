package com.engineeringwithspringboot.longrunningtasks.idempotent;

class BufferedDuplicateTest extends DuplicateContractTest {

    @Override
    protected String strategyKey() {
        return "buffered";
    }
}
