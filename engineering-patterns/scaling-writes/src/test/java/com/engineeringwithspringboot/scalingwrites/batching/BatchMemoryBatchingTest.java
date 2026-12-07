package com.engineeringwithspringboot.scalingwrites.batching;

class BatchMemoryBatchingTest extends BatchingContractTest {

    @Override
    protected String strategyKey() {
        return "batch-memory";
    }
}
