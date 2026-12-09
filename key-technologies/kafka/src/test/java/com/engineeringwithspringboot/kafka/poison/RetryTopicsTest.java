package com.engineeringwithspringboot.kafka.poison;

class RetryTopicsTest extends PoisonContractTest {

    @Override
    protected String strategy() {
        return "retry-topics";
    }
}
