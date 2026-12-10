package com.engineeringwithspringboot.datamodeling.snapshots;

class SnapshotPriceTest extends OrderTotalContractTest {

    @Override
    protected String strategy() {
        return "snapshot-price";
    }
}
