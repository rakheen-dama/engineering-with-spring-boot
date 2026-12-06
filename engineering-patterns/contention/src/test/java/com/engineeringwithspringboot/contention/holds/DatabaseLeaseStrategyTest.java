package com.engineeringwithspringboot.contention.holds;

class DatabaseLeaseStrategyTest extends SeatHoldContractTest {

    @Override
    protected String strategy() {
        return "lease-db";
    }
}
