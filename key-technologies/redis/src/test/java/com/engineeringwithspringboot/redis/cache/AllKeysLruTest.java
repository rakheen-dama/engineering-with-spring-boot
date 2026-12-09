package com.engineeringwithspringboot.redis.cache;

class AllKeysLruTest extends EvictionContractTest {

    @Override
    protected String strategy() {
        return "allkeys-lru";
    }
}
