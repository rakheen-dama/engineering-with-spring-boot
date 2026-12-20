package com.engineeringwithspringboot.showcase.strava.activity.activities;

import com.engineeringwithspringboot.showcase.strava.activity.people.Athlete;
import com.engineeringwithspringboot.showcase.strava.activity.support.Fact;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** One activity with everything but its route, which has an address of its own: this never waits for object storage. */
record ActivityPage(UUID activityId, Athlete athlete, ActivityType type, Instant startedAt, Instant endedAt, long distanceMeters,
                    int movingSeconds, int elapsedSeconds, int points, Outline outline,
                    @Schema(description = "DELETED only in the answer to a phone that saves it again") Activity.State state,
                    List<StateChange> states, long version, List<Fact> facts) {

    static ActivityPage of(Activity a, Athlete athlete, List<Fact> facts) {
        return new ActivityPage(a.id(), athlete, a.type(), a.startedAt(), a.endedAt(), a.figures().distanceMeters(),
                a.figures().movingSeconds(), a.figures().elapsedSeconds(), a.points(), a.outline(), a.state(), a.states(),
                a.version(), facts);
    }
}
