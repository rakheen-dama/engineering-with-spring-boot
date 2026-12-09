package com.engineeringwithspringboot.redis.cluster;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class UntaggedQueueTest extends JobQueueContractTest {

    @Override
    protected String strategy() {
        return "untagged";
    }
}
