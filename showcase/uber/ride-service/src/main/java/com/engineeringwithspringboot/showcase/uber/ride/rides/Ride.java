package com.engineeringwithspringboot.showcase.uber.ride.rides;

import com.engineeringwithspringboot.showcase.uber.ride.fares.Place;
import java.time.Instant;
import java.util.UUID;

/** A ride as its rider, its driver and the dispatcher see it. */
record Ride(UUID rideId, RideStatus status, String riderName, Driver driver, Place pickup, Place destination, int metres, int seconds,
            int cents, String currency, Instant requestedAt, Instant matchBy, Instant matchedAt, Instant pickedUpAt, Instant endedAt,
            CancelledBy cancelledBy, int asked) {

    /** From the match on, also if it was cancelled after that. */
    record Driver(String name, String car, String plate) {
    }

    enum CancelledBy { RIDER, DRIVER }
}
