package com.engineeringwithspringboot.postgres.connections;

class PooledTest extends ConnectionsContractTest {

    @Override
    protected String strategy() {
        return "pooled";
    }
}
