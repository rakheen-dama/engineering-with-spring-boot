package com.engineeringwithspringboot.strava.activity.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * What other services hear when an activity is saved, edited or deleted (contracts/events/activity.schema.json): its
 * whole state after the change, and the change's version, so a reader can tell a repeat or an old one.
 */
public record ActivityEvent(UUID activityId, String athleteId, String country, ActivityType type,
                            Activity.State state, Instant endedAt, int distanceMeters, long version) {
}
