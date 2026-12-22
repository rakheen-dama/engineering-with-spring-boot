package com.engineeringwithspringboot.showcase.strava.live.sessions;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** What a friend sees: the points that arrived since their cursor, in the order they arrived. */
record LiveView(UUID activityId, ActivityType type, LiveState state, int distanceMeters, int movingSeconds, LivePoints points,
                @Schema(description = "for the next poll's since") long next,
                @Schema(description = "when the server last heard from this phone") Instant heardAt, Instant serverTime) {
}
