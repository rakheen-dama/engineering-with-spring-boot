package com.engineeringwithspringboot.contention.seats;

class PessimisticBlockStrategyTest extends BlockBookingContractTest {

    @Override
    protected String strategy() {
        return "pessimistic";
    }
}
