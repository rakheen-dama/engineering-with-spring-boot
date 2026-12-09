package com.engineeringwithspringboot.timescaledb.storage;

class ColumnstoreChunksTest extends CompressionContractTest {

    @Override
    protected String strategy() {
        return "columnstore";
    }
}
