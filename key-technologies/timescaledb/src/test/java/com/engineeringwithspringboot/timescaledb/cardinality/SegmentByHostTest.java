package com.engineeringwithspringboot.timescaledb.cardinality;

class SegmentByHostTest extends CardinalityContractTest {

    @Override
    protected String strategy() {
        return "segment-by-host";
    }
}
