package com.engineeringwithspringboot.timescaledb.monitoring;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class SingleTierTest extends MonitoringContractTest {

    @Override
    protected String strategy() {
        return "single-tier";
    }
}
