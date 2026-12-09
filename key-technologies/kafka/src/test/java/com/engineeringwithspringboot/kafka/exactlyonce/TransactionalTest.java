package com.engineeringwithspringboot.kafka.exactlyonce;

class TransactionalTest extends ExactlyOnceContractTest {

    @Override
    protected String strategy() {
        return "transactional";
    }
}
