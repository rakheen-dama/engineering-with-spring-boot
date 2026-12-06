package com.engineeringwithspringboot.multistep.exactlyonce;

/** Episode 7: Temporal's retries are at-least-once, so the activities are episode 3's idempotent steps. */
class TemporalExactlyOnceTest extends ExactlyOnceContractTest {

    @Override
    protected String strategy() {
        return "temporal";
    }
}
