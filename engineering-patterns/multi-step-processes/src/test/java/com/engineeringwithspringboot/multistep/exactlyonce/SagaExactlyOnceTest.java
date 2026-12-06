package com.engineeringwithspringboot.multistep.exactlyonce;

/** Episode 4. */
class SagaExactlyOnceTest extends ExactlyOnceContractTest {

    @Override
    protected String strategy() {
        return "saga";
    }
}
