package com.engineeringwithspringboot.showcase.uber.matching.search;

import java.time.Instant;
import java.util.UUID;

/** Somebody at this place needs a driver, and doesn't wait beyond {@code matchBy}. */
public record RideRequest(UUID rideId, double lat, double lng, Instant matchBy) {
}
