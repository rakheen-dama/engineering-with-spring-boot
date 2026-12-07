package com.engineeringwithspringboot.scalingwrites.batching;

class BatchLogBatchingTest extends BatchingContractTest {

    @Override
    protected String strategyKey() {
        return "batch-log";
    }
}
