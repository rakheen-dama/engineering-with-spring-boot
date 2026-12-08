package com.engineeringwithspringboot.redis.lock;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class DelReleaseTest extends LockContractTest {

    @Override
    protected String strategy() {
        return "del-release";
    }
}
