package com.engineeringwithspringboot.longrunningtasks.liveness;

import org.junit.jupiter.api.Tag;

/** Expected to FAIL (episode 3): no lease, so the dead worker's job stays PROCESSING forever. */
@Tag("known-broken")
class QueuedLivenessTest extends LivenessContractTest {

    @Override
    protected String strategyKey() {
        return "queued";
    }
}
