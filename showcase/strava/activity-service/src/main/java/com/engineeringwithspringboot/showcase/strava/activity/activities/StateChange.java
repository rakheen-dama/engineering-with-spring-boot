package com.engineeringwithspringboot.showcase.strava.activity.activities;

import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/** What the athlete pressed, and when by the phone's clock. Never the server's: Monday's run may arrive on Thursday. */
record StateChange(@NotNull(message = "is required") State state, @NotNull(message = "is required") Instant at) {

    enum State { STARTED, PAUSED, COMPLETE }

    StateChange {
        // As exact as the route's times: a finer start would come after its own first point.
        at = at == null ? null : at.truncatedTo(ChronoUnit.MILLIS);
    }
}
