package com.engineeringwithspringboot.cdc.reservations;

class DurableJobTest extends ReservationExpiryContract {

    @Override
    protected String strategy() {
        return "durable-job";
    }
}
