package com.engineeringwithspringboot.redis.replication;

class WaitAckLockTest extends ReplicatedLockContractTest {

    @Override
    protected String strategy() {
        return "wait-ack";
    }
}
