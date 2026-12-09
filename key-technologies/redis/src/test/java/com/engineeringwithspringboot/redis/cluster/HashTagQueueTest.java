package com.engineeringwithspringboot.redis.cluster;

class HashTagQueueTest extends JobQueueContractTest {

    @Override
    protected String strategy() {
        return "hash-tag";
    }
}
