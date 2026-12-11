package com.engineeringwithspringboot.cassandra.jobs;

import org.junit.jupiter.api.Tag;

/** Episode 7 ❌: the head of the queue sits behind every tombstone; each take reads them all. */
@Tag("known-broken")
class DeleteAndScanTest extends JobQueueContractTest {

    @Override
    protected String strategy() {
        return "delete-and-scan";
    }
}
