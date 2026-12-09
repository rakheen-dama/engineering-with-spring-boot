package com.engineeringwithspringboot.kafka.durability;

class AcksAllTest extends AcksContractTest {

    @Override
    protected String strategy() {
        return "acks-all";
    }
}
