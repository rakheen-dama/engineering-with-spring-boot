package com.engineeringwithspringboot.uber.ride.domain;

import java.time.OffsetDateTime;
import java.util.UUID;

/** What a rider was told: price, distance and duration, good until {@code expiresAt}. */
public record Fare(UUID fareId, Place pickup, Place destination, int metres, int seconds, int cents,
                   OffsetDateTime expiresAt) {
}
