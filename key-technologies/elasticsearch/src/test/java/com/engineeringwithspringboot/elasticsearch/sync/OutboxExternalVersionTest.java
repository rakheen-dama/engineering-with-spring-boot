package com.engineeringwithspringboot.elasticsearch.sync;

class OutboxExternalVersionTest extends BookStoreContractTest {

    @Override
    protected String strategy() {
        return "outbox-external";
    }
}
