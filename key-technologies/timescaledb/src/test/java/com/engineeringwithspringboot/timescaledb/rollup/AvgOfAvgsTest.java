package com.engineeringwithspringboot.timescaledb.rollup;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class AvgOfAvgsTest extends DashboardContractTest {

    @Override
    protected String strategy() {
        return "avg-of-avgs";
    }
}
