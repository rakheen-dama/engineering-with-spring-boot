package com.engineeringwithspringboot.showcase.uber.ride.rides;

import com.engineeringwithspringboot.showcase.uber.ride.fares.Place;
import com.engineeringwithspringboot.showcase.uber.ride.support.Fact;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** How a driver stands: the offer that is open right now, the ride they are on, and until when they are left alone. */
record DriverNow(OpenOffer offer, Ride ride, Instant restingUntil, Instant serverTime, List<Fact> facts) {

    /** Without the destination, which a driver sees after accepting. */
    record OpenOffer(UUID offerId, UUID rideId, String riderName, Place pickup, int metres, int seconds, int cents, String currency,
                     Instant expiresAt) {
    }
}
