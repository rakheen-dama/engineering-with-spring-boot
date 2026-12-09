package com.engineeringwithspringboot.timescaledb.model;

class PlainTableTest extends MetricsContractTest {

    @Override
    protected String strategy() {
        return "plain-table";
    }
}
