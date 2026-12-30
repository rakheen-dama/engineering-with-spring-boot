package com.engineeringwithspringboot.uber.matching;

import java.time.Instant;
import java.util.UUID;

/** Somebody at this place needs a driver, and doesn't wait beyond {@code matchBy} (topic {@code uber.ride-requests}). */
public record RideRequest(UUID rideId, double lat, double lng, Instant matchBy) {
}
