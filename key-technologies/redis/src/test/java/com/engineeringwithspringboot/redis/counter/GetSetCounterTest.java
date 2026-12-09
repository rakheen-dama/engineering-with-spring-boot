package com.engineeringwithspringboot.redis.counter;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class GetSetCounterTest extends ViewCounterContractTest {

    @Override
    protected String strategy() {
        return "get-set";
    }
}
