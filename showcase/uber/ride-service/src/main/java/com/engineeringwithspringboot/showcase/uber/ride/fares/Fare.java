package com.engineeringwithspringboot.showcase.uber.ride.fares;

import java.time.Instant;
import java.util.UUID;

/** What a trip costs, good until {@code expiresAt}. */
record Fare(UUID fareId, Place pickup, Place destination, int metres, int seconds, int cents, String currency, Instant expiresAt,
            Instant serverTime) {
}
