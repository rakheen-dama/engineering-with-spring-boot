package com.engineeringwithspringboot.flink.dedup;

class DedupExpiringTest extends DedupStateContractTest {

    @Override
    protected String strategy() {
        return "dedup-expiring";
    }
}
