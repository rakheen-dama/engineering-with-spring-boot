package com.engineeringwithspringboot.contention.inventory;

class UnitPoolInventoryStrategyTest extends InventoryContractTest {

    @Override
    protected String strategy() {
        return "unit-pool";
    }
}
