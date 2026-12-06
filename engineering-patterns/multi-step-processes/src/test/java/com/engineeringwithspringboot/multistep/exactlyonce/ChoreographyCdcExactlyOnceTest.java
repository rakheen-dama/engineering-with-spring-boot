package com.engineeringwithspringboot.multistep.exactlyonce;

/** Episode 11: same workers, same idempotent steps, a different relay. */
class ChoreographyCdcExactlyOnceTest extends ExactlyOnceContractTest {

    @Override
    protected String strategy() {
        return "choreography-cdc";
    }
}
