package com.engineeringwithspringboot.contention.holds;

import org.junit.jupiter.api.Tag;

/** Expected to FAIL: the Redis hold is deleted, the Postgres sale never happens, Bob walks in. */
@Tag("known-broken")
class RedisLeaseCrashTest extends ConfirmCrashContractTest {

    @Override
    protected String strategy() {
        return "lease-redis";
    }
}
