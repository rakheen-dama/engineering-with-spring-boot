package com.engineeringwithspringboot.strava.leaderboard.effort;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

/** One activity, as far as a leaderboard cares. {@code counts} is false once it was deleted. */
public record Effort(UUID activityId, String athleteId, String country, String type, Instant endedAt, int metres,
                     boolean counts, long version) {

    /** The day it was run, however late it arrived. */
    public LocalDate day() {
        return LocalDate.ofInstant(endedAt, ZoneOffset.UTC);
    }
}
