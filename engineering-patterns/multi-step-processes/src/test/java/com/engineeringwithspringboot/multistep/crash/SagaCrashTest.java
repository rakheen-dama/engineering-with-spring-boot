package com.engineeringwithspringboot.multistep.crash;

/** Episode 4. */
class SagaCrashTest extends CrashContractTest {

    @Override
    protected String strategy() {
        return "saga";
    }
}
