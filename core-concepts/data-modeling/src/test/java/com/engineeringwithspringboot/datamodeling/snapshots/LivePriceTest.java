package com.engineeringwithspringboot.datamodeling.snapshots;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class LivePriceTest extends OrderTotalContractTest {

    @Override
    protected String strategy() {
        return "live-price";
    }
}
