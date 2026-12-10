package com.engineeringwithspringboot.vectordatabases.filter;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class HnswOnlyTest extends FilterContractTest {

    @Override
    protected String strategy() {
        return "hnsw-only";
    }
}
