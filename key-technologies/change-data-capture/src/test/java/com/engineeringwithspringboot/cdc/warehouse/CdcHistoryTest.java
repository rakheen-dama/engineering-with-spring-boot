package com.engineeringwithspringboot.cdc.warehouse;

class CdcHistoryTest extends WarehouseContract {

    @Override
    protected String strategy() {
        return "cdc-history";
    }
}
