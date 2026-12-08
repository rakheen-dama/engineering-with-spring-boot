package com.engineeringwithspringboot.elasticsearch.sync;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class DualWriteTest extends BookStoreContractTest {

    @Override
    protected String strategy() {
        return "dual-write";
    }
}
