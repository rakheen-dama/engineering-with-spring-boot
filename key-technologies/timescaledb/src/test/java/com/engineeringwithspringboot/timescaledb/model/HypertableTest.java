package com.engineeringwithspringboot.timescaledb.model;

class HypertableTest extends MetricsContractTest {

    @Override
    protected String strategy() {
        return "hypertable";
    }
}
