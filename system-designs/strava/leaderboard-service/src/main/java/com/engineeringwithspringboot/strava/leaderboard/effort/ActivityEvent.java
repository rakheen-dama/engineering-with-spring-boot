package com.engineeringwithspringboot.strava.leaderboard.effort;

import java.time.Instant;
import java.util.UUID;

/** What this service reads of activity-service's event (contracts/events/activity.schema.json). */
public record ActivityEvent(UUID activityId, String athleteId, String country, String type, String state,
                            Instant endedAt, int distanceMeters, long version) {

    public Effort effort() {
        return new Effort(activityId, athleteId, country, type, endedAt, distanceMeters, !state.equals("DELETED"),
                version);
    }
}
