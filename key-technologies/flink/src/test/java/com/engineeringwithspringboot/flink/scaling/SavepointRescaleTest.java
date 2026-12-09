package com.engineeringwithspringboot.flink.scaling;

class SavepointRescaleTest extends RescaleContractTest {

    @Override
    protected String strategy() {
        return "savepoint-rescale";
    }
}
