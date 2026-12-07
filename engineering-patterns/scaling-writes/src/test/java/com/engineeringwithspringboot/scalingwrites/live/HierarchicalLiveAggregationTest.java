package com.engineeringwithspringboot.scalingwrites.live;

class HierarchicalLiveAggregationTest extends LiveAggregationContractTest {

    @Override
    protected String strategyKey() {
        return "live-hierarchical";
    }
}
