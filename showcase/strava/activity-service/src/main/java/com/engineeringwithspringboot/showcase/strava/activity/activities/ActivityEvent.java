package com.engineeringwithspringboot.showcase.strava.activity.activities;

import java.time.Instant;
import java.util.UUID;

/** How an activity stands after a change (contracts/events/activity.schema.json). */
record ActivityEvent(UUID activityId, String athleteId, String country, ActivityType type, Activity.State state, Instant endedAt,
                     long distanceMeters, long version) {

    static ActivityEvent of(Activity activity) {
        return new ActivityEvent(activity.id(), activity.athleteId(), activity.country(), activity.type(), activity.state(),
                activity.endedAt(), activity.figures().distanceMeters(), activity.version());
    }
}
