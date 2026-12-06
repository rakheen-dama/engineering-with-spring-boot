package com.engineeringwithspringboot.contention.seats;

import org.junit.jupiter.api.Tag;

/** Expected to FAIL: the counter is right, seat A5 is sold many times over. */
@Tag("known-broken")
class SeatCounterOnlyStrategyTest extends SeatBookingContractTest {

    @Override
    protected String strategy() {
        return "seat-counter-only";
    }
}
