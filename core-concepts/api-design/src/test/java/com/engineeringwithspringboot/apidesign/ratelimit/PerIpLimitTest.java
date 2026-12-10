package com.engineeringwithspringboot.apidesign.ratelimit;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class PerIpLimitTest extends RateLimitContractTest {

    @Override
    protected String limiter() {
        return "per-ip";
    }
}
