package com.engineeringwithspringboot.redis.ratelimit;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class FixedWindowNaiveTest extends RateLimiterContractTest {

    @Override
    protected String strategy() {
        return "fixed-naive";
    }
}
