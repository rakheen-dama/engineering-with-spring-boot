package com.engineeringwithspringboot.consistenthashing.hotkeys;

class HotReplicasReadsTest extends HotReadsContractTest {

    @Override
    String strategy() {
        return "hot-replicas";
    }
}
