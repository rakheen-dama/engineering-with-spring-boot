package com.engineeringwithspringboot.kafka.retries;

class IdempotentProducerTest extends RetryContractTest {

    @Override
    protected String strategy() {
        return "idempotent-producer";
    }
}
