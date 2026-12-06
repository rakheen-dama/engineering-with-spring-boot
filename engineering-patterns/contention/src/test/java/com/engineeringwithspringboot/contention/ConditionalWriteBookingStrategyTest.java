package com.engineeringwithspringboot.contention;

/** Episode 2. The check moves into the UPDATE's WHERE clause. */
class ConditionalWriteBookingStrategyTest extends BookingStrategyContractTest {

    @Override
    protected String strategy() {
        return "conditional-write";
    }
}
