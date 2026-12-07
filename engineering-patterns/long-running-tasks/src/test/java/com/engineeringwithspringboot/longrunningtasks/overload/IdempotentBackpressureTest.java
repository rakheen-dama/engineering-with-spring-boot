package com.engineeringwithspringboot.longrunningtasks.overload;

import org.junit.jupiter.api.Tag;

/**
 * Expected to FAIL (episode 6): everything is accepted, Redis reaches its memory limit, and from
 * then on it refuses the pushes and also the workers' takes (moving a job to "in flight" needs
 * a little memory). When the workers recover there is nothing they can take: the queue is stuck.
 */
@Tag("known-broken")
class IdempotentBackpressureTest extends BackpressureContractTest {

    @Override
    protected String strategyKey() {
        return "idempotent";
    }
}
