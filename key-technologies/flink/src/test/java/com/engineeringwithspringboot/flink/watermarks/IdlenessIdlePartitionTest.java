package com.engineeringwithspringboot.flink.watermarks;

class IdlenessIdlePartitionTest extends IdlePartitionContractTest {

    @Override
    protected String strategy() {
        return "idleness";
    }
}
