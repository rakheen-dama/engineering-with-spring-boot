package com.engineeringwithspringboot.apidesign.ratelimit;

class PerCallerLimitTest extends RateLimitContractTest {

    @Override
    protected String limiter() {
        return "per-caller";
    }
}
