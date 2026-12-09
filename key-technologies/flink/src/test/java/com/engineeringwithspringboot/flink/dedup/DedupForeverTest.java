package com.engineeringwithspringboot.flink.dedup;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class DedupForeverTest extends DedupStateContractTest {

    @Override
    protected String strategy() {
        return "dedup-forever";
    }
}
