package com.engineeringwithspringboot.contention;

/** Episode 5. Version check + retry. Watch the printed line for how hard it worked. */
class OptimisticBookingStrategyTest extends BookingStrategyContractTest {

    @Override
    protected String strategy() {
        return "optimistic";
    }
}
