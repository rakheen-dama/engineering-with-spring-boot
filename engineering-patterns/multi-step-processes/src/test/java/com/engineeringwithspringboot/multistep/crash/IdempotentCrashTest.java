package com.engineeringwithspringboot.multistep.crash;

/** Episode 3: still recovers from crashes between steps. */
class IdempotentCrashTest extends CrashContractTest {

    @Override
    protected String strategy() {
        return "idempotent";
    }
}
