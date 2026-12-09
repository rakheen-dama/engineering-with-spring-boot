package com.engineeringwithspringboot.timescaledb.storage;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class RowstoreChunksTest extends CompressionContractTest {

    @Override
    protected String strategy() {
        return "rowstore";
    }
}
