package com.engineeringwithspringboot.timescaledb.retention;

class DropChunksTest extends RetentionContractTest {

    @Override
    protected String strategy() {
        return "drop-chunks";
    }
}
