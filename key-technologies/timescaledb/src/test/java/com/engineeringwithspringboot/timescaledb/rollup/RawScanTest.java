package com.engineeringwithspringboot.timescaledb.rollup;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class RawScanTest extends DashboardContractTest {

    @Override
    protected String strategy() {
        return "raw-scan";
    }
}
