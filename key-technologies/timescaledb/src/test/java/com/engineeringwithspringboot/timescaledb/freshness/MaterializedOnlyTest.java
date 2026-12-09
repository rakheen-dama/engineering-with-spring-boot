package com.engineeringwithspringboot.timescaledb.freshness;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class MaterializedOnlyTest extends FreshnessContractTest {

    @Override
    protected String strategy() {
        return "materialized-only";
    }
}
