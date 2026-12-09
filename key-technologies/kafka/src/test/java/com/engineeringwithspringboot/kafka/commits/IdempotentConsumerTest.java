package com.engineeringwithspringboot.kafka.commits;

class IdempotentConsumerTest extends CommitTimingContractTest {

    @Override
    protected String strategy() {
        return "idempotent-consumer";
    }
}
