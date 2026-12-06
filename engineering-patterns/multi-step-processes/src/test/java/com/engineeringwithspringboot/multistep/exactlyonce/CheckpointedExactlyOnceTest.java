package com.engineeringwithspringboot.multistep.exactlyonce;

import org.junit.jupiter.api.Tag;

/** Episode 2: the retried step isn't idempotent, so the customer is charged (and emailed) twice. Expected to fail. */
@Tag("known-broken")
class CheckpointedExactlyOnceTest extends ExactlyOnceContractTest {

    @Override
    protected String strategy() {
        return "checkpointed";
    }
}
