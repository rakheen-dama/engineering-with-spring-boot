package com.engineeringwithspringboot.multistep.crash;

import org.junit.jupiter.api.Tag;

/** Episode 6: commit to Postgres, die, never publish to Kafka. The order stops. Expected to fail. */
@Tag("known-broken")
class ChoreographyDualWriteCrashTest extends CrashContractTest {

    @Override
    protected String strategy() {
        return "choreography-dual-write";
    }
}
