package com.engineeringwithspringboot.contention;

/** Episode 5, the pessimistic side: read the row under FOR UPDATE, decide in Java, write. */
class ForUpdateBookingStrategyTest extends BookingStrategyContractTest {

    @Override
    protected String strategy() {
        return "for-update";
    }
}
