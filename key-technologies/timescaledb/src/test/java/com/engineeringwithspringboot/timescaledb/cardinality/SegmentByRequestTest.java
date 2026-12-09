package com.engineeringwithspringboot.timescaledb.cardinality;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class SegmentByRequestTest extends CardinalityContractTest {

    @Override
    protected String strategy() {
        return "segment-by-request";
    }
}
