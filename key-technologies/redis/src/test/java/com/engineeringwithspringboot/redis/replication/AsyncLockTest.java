package com.engineeringwithspringboot.redis.replication;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class AsyncLockTest extends ReplicatedLockContractTest {

    @Override
    protected String strategy() {
        return "async-lock";
    }
}
