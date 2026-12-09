package com.engineeringwithspringboot.redis.cache;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class NoEvictionTest extends EvictionContractTest {

    @Override
    protected String strategy() {
        return "noeviction";
    }
}
