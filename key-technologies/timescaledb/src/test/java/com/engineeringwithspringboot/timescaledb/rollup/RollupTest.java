package com.engineeringwithspringboot.timescaledb.rollup;

class RollupTest extends DashboardContractTest {

    @Override
    protected String strategy() {
        return "rollup";
    }
}
