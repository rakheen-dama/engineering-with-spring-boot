package com.engineeringwithspringboot.flink.windows;

class AggregateTest extends WindowStateContractTest {

    @Override
    protected String strategy() {
        return "aggregate";
    }
}
