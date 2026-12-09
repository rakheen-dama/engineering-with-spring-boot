package com.engineeringwithspringboot.flink.fraud;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class VelocityTumblingTest extends FraudContractTest {

    @Override
    protected String strategy() {
        return "velocity-tumbling";
    }
}
