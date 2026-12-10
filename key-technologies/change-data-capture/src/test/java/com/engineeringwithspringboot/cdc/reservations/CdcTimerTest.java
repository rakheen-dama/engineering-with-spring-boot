package com.engineeringwithspringboot.cdc.reservations;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class CdcTimerTest extends ReservationExpiryContract {

    @Override
    protected String strategy() {
        return "cdc-timer";
    }
}
