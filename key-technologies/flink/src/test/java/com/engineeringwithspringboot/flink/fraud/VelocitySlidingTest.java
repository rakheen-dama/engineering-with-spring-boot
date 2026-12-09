package com.engineeringwithspringboot.flink.fraud;

class VelocitySlidingTest extends FraudContractTest {

    @Override
    protected String strategy() {
        return "velocity-sliding";
    }
}
