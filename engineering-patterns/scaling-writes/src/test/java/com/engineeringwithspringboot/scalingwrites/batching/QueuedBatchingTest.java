package com.engineeringwithspringboot.scalingwrites.batching;

import org.junit.jupiter.api.Tag;

/** Episode 4: one transaction per event, so 1,000 likes are 1,000 row writes. */
@Tag("known-broken")
class QueuedBatchingTest extends BatchingContractTest {

    @Override
    protected String strategyKey() {
        return "queued";
    }
}
