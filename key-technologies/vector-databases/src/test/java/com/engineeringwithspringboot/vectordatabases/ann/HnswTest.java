package com.engineeringwithspringboot.vectordatabases.ann;

class HnswTest extends AnnContractTest {

    @Override
    protected String strategy() {
        return "hnsw";
    }
}
