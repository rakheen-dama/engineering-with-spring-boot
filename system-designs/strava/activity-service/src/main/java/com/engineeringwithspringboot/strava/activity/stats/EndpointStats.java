package com.engineeringwithspringboot.strava.activity.stats;

import com.engineeringwithspringboot.strava.activity.domain.GpsPoint;
import com.engineeringwithspringboot.strava.activity.domain.StateChange;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Episode 2's ❌ option: time is end minus start, and distance joins up every two neighbouring points. Right until the
 * athlete pauses: the pause counts as running, and so does the way from where they paused to where they went on.
 */
public class EndpointStats implements ActivityStats {

    @Override
    public Stats of(List<GpsPoint> points, List<StateChange> states, Instant until) {
        int seconds = (int) Duration.between(states.getFirst().at(), until).toSeconds();
        double metres = 0;
        for (int i = 1; i < points.size(); i++) {
            metres += points.get(i - 1).metresTo(points.get(i));
        }
        return new Stats((int) Math.round(metres), seconds, seconds);
    }
}
