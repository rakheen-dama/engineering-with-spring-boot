package com.engineeringwithspringboot.showcase.strava.live.sessions;

import com.engineeringwithspringboot.showcase.strava.live.support.InvalidInput;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/** Where an athlete is now (contracts/live.md, "What a phone sends"). */
record LiveUpdate(
        @NotNull(message = "is required") UUID activityId,
        @NotNull(message = "is required") ActivityType type,
        @NotNull(message = "is required") LiveState state,
        @NotNull(message = "is required") @PositiveOrZero(message = "must not be negative") Integer distanceMeters,
        @NotNull(message = "is required") @PositiveOrZero(message = "must not be negative") Integer movingSeconds,
        @NotNull(message = "is required") @Valid LivePoints points) {

    private static final Duration MAY_BE_AHEAD = Duration.ofMinutes(10);

    /** What the annotations can't say. Ids sort by their time, so one from the future would keep every later activity out. */
    void check(Instant now) {
        if (activityId.version() != 7 || activityId.variant() != 2) {
            throw new InvalidInput("activityId", "must be a UUIDv7");
        }
        if (activityId.getMostSignificantBits() >>> 16 > now.plus(MAY_BE_AHEAD).toEpochMilli()) {
            throw new InvalidInput("activityId", "must not be from the future");
        }
        points.check();
    }
}
