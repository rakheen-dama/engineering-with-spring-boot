package com.engineeringwithspringboot.scalingwrites.reshard;

class SlotMigrationReshardTest extends ReshardContractTest {

    @Override
    protected String strategyKey() {
        return "slot-migration";
    }
}
