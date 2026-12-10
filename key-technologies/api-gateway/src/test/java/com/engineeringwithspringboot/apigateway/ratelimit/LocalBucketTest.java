package com.engineeringwithspringboot.apigateway.ratelimit;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class LocalBucketTest extends RateLimitContractTest {

    @Override
    protected String strategy() {
        return "local-bucket";
    }
}
