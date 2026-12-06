package com.engineeringwithspringboot.contention.seats;

class SeatConditionalWriteStrategyTest extends SeatBookingContractTest {

    @Override
    protected String strategy() {
        return "seat-conditional-write";
    }
}
