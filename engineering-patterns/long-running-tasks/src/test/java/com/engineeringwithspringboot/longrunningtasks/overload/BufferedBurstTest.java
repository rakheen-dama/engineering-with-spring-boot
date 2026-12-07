package com.engineeringwithspringboot.longrunningtasks.overload;

class BufferedBurstTest extends BurstContractTest {

    @Override
    protected String strategyKey() {
        return "buffered";
    }
}
