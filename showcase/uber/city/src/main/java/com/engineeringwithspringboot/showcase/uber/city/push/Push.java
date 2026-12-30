package com.engineeringwithspringboot.showcase.uber.city.push;

import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.UUID;

/** What a push says: there is something to look at. Nothing about the rider. */
record Push(@NotNull(message = "is required") UUID offerId, @NotNull(message = "is required") Instant expiresAt) {
}
