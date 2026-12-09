package com.engineeringwithspringboot.flink.scaling;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class RestartFreshTest extends RescaleContractTest {

    @Override
    protected String strategy() {
        return "restart-fresh";
    }
}
