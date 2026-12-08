package com.engineeringwithspringboot.redis.ratelimit;

class FixedWindowTest extends RateLimiterContractTest {

    @Override
    protected String strategy() {
        return "fixed";
    }
}
