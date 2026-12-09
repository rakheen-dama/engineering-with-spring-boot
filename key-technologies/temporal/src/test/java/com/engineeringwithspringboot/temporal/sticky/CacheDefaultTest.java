package com.engineeringwithspringboot.temporal.sticky;

class CacheDefaultTest extends WorkflowCacheContractTest {

    @Override
    String strategy() {
        return "cache-default";
    }
}
