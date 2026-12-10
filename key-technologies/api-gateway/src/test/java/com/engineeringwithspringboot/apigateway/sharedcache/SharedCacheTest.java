package com.engineeringwithspringboot.apigateway.sharedcache;

class SharedCacheTest extends SharedCacheContractTest {

    @Override
    protected String strategy() {
        return "shared-cache";
    }
}
