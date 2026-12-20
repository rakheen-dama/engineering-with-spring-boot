package com.engineeringwithspringboot.showcase.strava.activity.activities;

import com.engineeringwithspringboot.showcase.strava.activity.routes.RouteTable;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * A saved activity. The id is the phone's, so it names one only together with the athlete.
 *
 * @param country the athlete's when it was saved, wherever they live now
 */
record Activity(String athleteId, UUID id, ActivityType type, State state, List<StateChange> states, Instant startedAt,
                Instant endedAt, Figures figures, int points, String country, Outline outline, boolean archived, long version) {

    enum State { COMPLETE, DELETED }

    boolean isDeleted() {
        return state == State.DELETED;
    }

    LocalDate month() {
        return RouteTable.monthOf(startedAt);
    }

    Activity changed(ActivityType type, State state) {
        return new Activity(athleteId, id, type, state, states, startedAt, endedAt, figures, points, country,
                state == State.DELETED ? Outline.NONE : outline, archived, version + 1);
    }
}
