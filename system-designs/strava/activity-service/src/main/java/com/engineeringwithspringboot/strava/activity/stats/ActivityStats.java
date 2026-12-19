package com.engineeringwithspringboot.strava.activity.stats;

import com.engineeringwithspringboot.strava.activity.domain.GpsPoint;
import com.engineeringwithspringboot.strava.activity.domain.StateChange;
import java.time.Instant;
import java.util.List;

/** Episode 2: an activity's time and distance, from its points and its log of state changes. */
public interface ActivityStats {

    record Stats(int distanceMeters, int movingSeconds, int elapsedSeconds) {
    }

    /** {@code until}: the end of the activity, or the last moment known of one still being recorded. */
    Stats of(List<GpsPoint> points, List<StateChange> states, Instant until);
}
