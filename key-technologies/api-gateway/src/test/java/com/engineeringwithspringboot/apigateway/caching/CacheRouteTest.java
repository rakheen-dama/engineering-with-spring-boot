package com.engineeringwithspringboot.apigateway.caching;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class CacheRouteTest extends CachingContractTest {

    @Override
    protected String strategy() {
        return "cache-route";
    }
}
