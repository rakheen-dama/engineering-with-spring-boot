package com.engineeringwithspringboot.longrunningtasks.liveness;

import org.junit.jupiter.api.Tag;

/** Expected to FAIL (episode 3): the long job outlives its lease and a second worker starts it too. */
@Tag("known-broken")
class FixedLeaseLivenessTest extends LivenessContractTest {

    @Override
    protected String strategyKey() {
        return "fixed-lease";
    }
}
