package com.engineeringwithspringboot.multistep.compensation;

/** Episode 4: a failed step is undone in reverse, and the undos survive crashes and retries. */
class SagaCompensationTest extends CompensationContractTest {

    @Override
    protected String strategy() {
        return "saga";
    }
}
