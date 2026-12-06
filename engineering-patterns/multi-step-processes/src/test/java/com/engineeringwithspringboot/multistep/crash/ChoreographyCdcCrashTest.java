package com.engineeringwithspringboot.multistep.crash;

/** Episode 11: the next event is in the WAL the moment the transaction commits. */
class ChoreographyCdcCrashTest extends CrashContractTest {

    @Override
    protected String strategy() {
        return "choreography-cdc";
    }
}
