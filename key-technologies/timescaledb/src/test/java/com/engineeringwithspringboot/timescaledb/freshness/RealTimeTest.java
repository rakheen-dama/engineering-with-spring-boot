package com.engineeringwithspringboot.timescaledb.freshness;

class RealTimeTest extends FreshnessContractTest {

    @Override
    protected String strategy() {
        return "real-time";
    }
}
