package com.engineeringwithspringboot.scalingwrites.crash;

import org.junit.jupiter.api.Tag;

/** Episode 4: the acknowledged likes lived only in the dead process's memory. */
@Tag("known-broken")
class BatchMemoryCrashTest extends CrashContractTest {

    @Override
    protected String strategyKey() {
        return "batch-memory";
    }
}
