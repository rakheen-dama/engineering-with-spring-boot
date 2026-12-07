package com.engineeringwithspringboot.longrunningtasks.dlq;

import org.junit.jupiter.api.Tag;

/** Expected to FAIL (episode 4): no attempt limit, so the poison jobs are handed out (and crash a worker) forever. */
@Tag("known-broken")
class HeartbeatPoisonTest extends PoisonContractTest {

    @Override
    protected String strategyKey() {
        return "heartbeat";
    }
}
