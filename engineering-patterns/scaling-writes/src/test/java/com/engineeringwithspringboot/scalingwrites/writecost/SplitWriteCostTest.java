package com.engineeringwithspringboot.scalingwrites.writecost;

class SplitWriteCostTest extends WriteCostContractTest {

    @Override
    protected String strategyKey() {
        return "split";
    }
}
