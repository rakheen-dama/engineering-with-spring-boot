package com.engineeringwithspringboot.redis.ratelimit;

class SlidingWindowTest extends RateLimiterContractTest {

    @Override
    protected String strategy() {
        return "sliding";
    }
}
