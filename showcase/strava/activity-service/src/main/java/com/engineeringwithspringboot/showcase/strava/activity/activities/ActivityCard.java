package com.engineeringwithspringboot.showcase.strava.activity.activities;

import com.engineeringwithspringboot.showcase.strava.activity.people.Athlete;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** An activity in a list. */
@Schema(name = "Activity")
record ActivityCard(UUID activityId, Athlete athlete, ActivityType type, Instant startedAt, Instant endedAt, long distanceMeters,
                    int movingSeconds, int elapsedSeconds, int points, Outline outline) {
}
