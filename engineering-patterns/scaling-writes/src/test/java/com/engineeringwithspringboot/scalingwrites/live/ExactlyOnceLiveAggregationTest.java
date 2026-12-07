package com.engineeringwithspringboot.scalingwrites.live;

class ExactlyOnceLiveAggregationTest extends LiveAggregationContractTest {

    @Override
    protected String strategyKey() {
        return "live-exactly-once";
    }
}
