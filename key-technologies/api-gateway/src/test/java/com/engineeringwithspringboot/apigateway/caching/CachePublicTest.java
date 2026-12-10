package com.engineeringwithspringboot.apigateway.caching;

class CachePublicTest extends CachingContractTest {

    @Override
    protected String strategy() {
        return "cache-public";
    }
}
