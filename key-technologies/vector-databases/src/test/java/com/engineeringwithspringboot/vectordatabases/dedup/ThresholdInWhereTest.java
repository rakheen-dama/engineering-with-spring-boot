package com.engineeringwithspringboot.vectordatabases.dedup;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class ThresholdInWhereTest extends DedupContractTest {

    @Override
    protected String strategy() {
        return "threshold-in-where";
    }
}
