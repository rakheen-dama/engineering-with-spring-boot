package com.engineeringwithspringboot.uber.ride.handoff;

import java.time.Instant;
import java.util.UUID;

/** Somebody needs a driver (topic {@code uber.ride-requests}). After {@code matchBy} nobody waits any more. */
public record RideRequested(UUID rideId, double lat, double lng, Instant matchBy) {
}
