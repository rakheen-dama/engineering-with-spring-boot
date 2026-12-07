package com.engineeringwithspringboot.longrunningtasks.handoff;

import org.junit.jupiter.api.Tag;

/** Expected to FAIL (episode 2): the job stays PENDING forever; its id never reached Redis. */
@Tag("known-broken")
class QueuedNoSweeperHandoffTest extends HandoffContractTest {

    @Override
    protected String strategyKey() {
        return "queued-no-sweeper";
    }
}
