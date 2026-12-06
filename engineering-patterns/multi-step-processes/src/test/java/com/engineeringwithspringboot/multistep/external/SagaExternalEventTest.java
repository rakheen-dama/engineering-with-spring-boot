package com.engineeringwithspringboot.multistep.external;

/** Episode 5: the wait lives in the orders table, so any instance can take the pick. */
class SagaExternalEventTest extends ExternalEventContractTest {

    @Override
    protected String strategy() {
        return "saga";
    }
}
