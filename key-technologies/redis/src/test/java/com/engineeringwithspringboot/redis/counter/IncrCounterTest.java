package com.engineeringwithspringboot.redis.counter;

class IncrCounterTest extends ViewCounterContractTest {

    @Override
    protected String strategy() {
        return "incr";
    }
}
