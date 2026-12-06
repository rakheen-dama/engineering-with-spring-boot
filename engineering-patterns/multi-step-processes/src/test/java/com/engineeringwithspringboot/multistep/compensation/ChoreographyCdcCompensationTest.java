package com.engineeringwithspringboot.multistep.compensation;

/** Episode 11: compensation events travel through the WAL too. */
class ChoreographyCdcCompensationTest extends CompensationContractTest {

    @Override
    protected String strategy() {
        return "choreography-cdc";
    }
}
