package com.engineeringwithspringboot.multistep.crash;

/** Episode 7: a dead activity attempt is retried; finished activities are never re-run. */
class TemporalCrashTest extends CrashContractTest {

    @Override
    protected String strategy() {
        return "temporal";
    }
}
