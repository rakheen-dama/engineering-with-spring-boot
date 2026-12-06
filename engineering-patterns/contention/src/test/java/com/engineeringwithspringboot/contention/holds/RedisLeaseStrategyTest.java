package com.engineeringwithspringboot.contention.holds;

/** Holding in Redis works fine. The trouble is confirming - see RedisLeaseCrashTest. */
class RedisLeaseStrategyTest extends SeatHoldContractTest {

    @Override
    protected String strategy() {
        return "lease-redis";
    }
}
