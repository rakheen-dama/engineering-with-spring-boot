package com.engineeringwithspringboot.redis.lock;

class TokenReleaseTest extends LockContractTest {

    @Override
    protected String strategy() {
        return "token-release";
    }
}
