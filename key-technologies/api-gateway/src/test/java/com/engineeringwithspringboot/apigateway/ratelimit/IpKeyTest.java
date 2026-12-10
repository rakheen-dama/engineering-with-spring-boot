package com.engineeringwithspringboot.apigateway.ratelimit;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class IpKeyTest extends RateLimitContractTest {

    @Override
    protected String strategy() {
        return "ip-key";
    }
}
