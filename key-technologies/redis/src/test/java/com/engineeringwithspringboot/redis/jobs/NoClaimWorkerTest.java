package com.engineeringwithspringboot.redis.jobs;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class NoClaimWorkerTest extends StreamWorkerContractTest {

    @Override
    protected String strategy() {
        return "no-claim";
    }
}
