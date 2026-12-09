package com.engineeringwithspringboot.kafka.rebuild;

class CompactedTest extends RebuildContractTest {

    @Override
    protected String strategy() {
        return "compacted";
    }
}
