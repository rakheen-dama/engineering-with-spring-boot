package com.engineeringwithspringboot.vectordatabases.dedup;

class MaterializedCteTest extends DedupContractTest {

    @Override
    protected String strategy() {
        return "materialized-cte";
    }
}
