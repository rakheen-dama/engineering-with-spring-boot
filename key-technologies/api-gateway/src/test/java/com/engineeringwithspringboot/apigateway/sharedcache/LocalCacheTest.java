package com.engineeringwithspringboot.apigateway.sharedcache;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class LocalCacheTest extends SharedCacheContractTest {

    @Override
    protected String strategy() {
        return "local-cache";
    }
}
