package com.engineeringwithspringboot.cdc.warehouse;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class BatchCopyTest extends WarehouseContract {

    @Override
    protected String strategy() {
        return "batch-copy";
    }
}
