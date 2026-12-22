package com.engineeringwithspringboot.showcase.strava.live.sessions;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** The friends who are out right now, or were until a few minutes ago. */
record FriendsOut(List<Out> items, Instant serverTime) {

    record Out(String athleteId, UUID activityId, ActivityType type, LiveState state, int distanceMeters, int movingSeconds,
               Instant heardAt) {
    }
}
