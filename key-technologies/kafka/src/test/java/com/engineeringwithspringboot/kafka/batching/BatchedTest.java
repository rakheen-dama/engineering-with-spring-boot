package com.engineeringwithspringboot.kafka.batching;

class BatchedTest extends BatchingContractTest {

    @Override
    protected String strategy() {
        return "batched";
    }
}
