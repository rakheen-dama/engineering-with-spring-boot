package com.engineeringwithspringboot.longrunningtasks.dlq;

class DlqPoisonTest extends PoisonContractTest {

    @Override
    protected String strategyKey() {
        return "dlq";
    }
}
