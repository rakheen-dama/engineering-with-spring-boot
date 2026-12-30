package com.engineeringwithspringboot.uber.city.phone;

import java.time.Instant;
import java.util.UUID;

/** What a push says: somebody at this place needs a ride. */
public record Offer(UUID offerId, UUID rideId, double lat, double lng, Instant expiresAt) {
}
