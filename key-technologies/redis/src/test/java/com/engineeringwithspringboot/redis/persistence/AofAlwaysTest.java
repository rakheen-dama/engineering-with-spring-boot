package com.engineeringwithspringboot.redis.persistence;

class AofAlwaysTest extends PersistenceContractTest {

    @Override
    protected String strategy() {
        return "aof-always";
    }
}
