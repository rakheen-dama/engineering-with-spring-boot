package com.engineeringwithspringboot.multistep.crash;

import org.junit.jupiter.api.Tag;

/** Episode 1: nothing remembers the order once the thread is gone. Expected to fail. */
@Tag("known-broken")
class NaiveCrashTest extends CrashContractTest {

    @Override
    protected String strategy() {
        return "naive";
    }
}
