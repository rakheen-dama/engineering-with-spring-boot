package com.engineeringwithspringboot.multistep.exactlyonce;

/** Episode 6: Kafka redelivers, idempotent steps absorb it. */
class ChoreographyExactlyOnceTest extends ExactlyOnceContractTest {

    @Override
    protected String strategy() {
        return "choreography";
    }
}
