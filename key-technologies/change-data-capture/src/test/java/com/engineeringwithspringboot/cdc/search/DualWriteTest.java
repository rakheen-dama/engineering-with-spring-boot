package com.engineeringwithspringboot.cdc.search;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class DualWriteTest extends IndexSyncContract {

    @Override
    protected String strategy() {
        return "dual-write";
    }
}
