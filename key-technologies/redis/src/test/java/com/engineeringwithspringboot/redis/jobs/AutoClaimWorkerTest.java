package com.engineeringwithspringboot.redis.jobs;

class AutoClaimWorkerTest extends StreamWorkerContractTest {

    @Override
    protected String strategy() {
        return "autoclaim";
    }
}
