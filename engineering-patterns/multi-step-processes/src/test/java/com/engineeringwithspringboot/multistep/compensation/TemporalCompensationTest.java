package com.engineeringwithspringboot.multistep.compensation;

/** Episode 7: compensation with Temporal's Saga helper. */
class TemporalCompensationTest extends CompensationContractTest {

    @Override
    protected String strategy() {
        return "temporal";
    }
}
