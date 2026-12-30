package com.engineeringwithspringboot.uber.ride.domain;

import java.time.OffsetDateTime;
import java.util.UUID;

/** A ride as its rider and its driver see it. */
public record Ride(UUID rideId, String riderId, String status, String driverId, Place pickup, Place destination,
                   int cents, OffsetDateTime matchBy) {
}
