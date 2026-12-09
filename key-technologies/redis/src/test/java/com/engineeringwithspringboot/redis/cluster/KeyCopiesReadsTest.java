package com.engineeringwithspringboot.redis.cluster;

class KeyCopiesReadsTest extends HotKeyContractTest {

    @Override
    protected String strategy() {
        return "hot-copies";
    }
}
