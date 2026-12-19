package com.engineeringwithspringboot.strava.activity.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** An activity as stored, without its route. */
public record Activity(UUID id, String athleteId, ActivityType type, State state, List<StateChange> states,
                       Instant startedAt, Instant endedAt, int distanceMeters, int movingSeconds, int elapsedSeconds,
                       int points, boolean archived, long version) {

    /** DELETED stays as a row: a phone that syncs the activity again must not bring it back. */
    public enum State { RECORDING, COMPLETE, DELETED }
}
