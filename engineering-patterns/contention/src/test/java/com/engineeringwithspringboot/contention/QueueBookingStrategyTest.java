package com.engineeringwithspringboot.contention;

/** Episode 8. One writer per event, so the naive algorithm becomes safe. */
class QueueBookingStrategyTest extends BookingStrategyContractTest {

    @Override
    protected String strategy() {
        return "queue";
    }
}
