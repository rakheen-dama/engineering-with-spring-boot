package com.engineeringwithspringboot.strava.activity.stats;

import com.engineeringwithspringboot.strava.activity.domain.GpsPoint;
import com.engineeringwithspringboot.strava.activity.domain.StateChange;
import com.engineeringwithspringboot.strava.activity.domain.StateChange.State;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Episode 2's fix: the log cuts the activity into segments, each from a STARTED to the next PAUSED (or the end).
 * Moving time is the sum of the segments, and distance only joins points of the same segment.
 */
public class SegmentStats implements ActivityStats {

    @Override
    public Stats of(List<GpsPoint> points, List<StateChange> states, Instant until) {
        double metres = 0;
        var moving = Duration.ZERO;
        int next = 0;                                       // the first point not looked at yet
        for (int s = 0; s < states.size(); s++) {
            if (states.get(s).state() != State.STARTED) {
                continue;
            }
            var from = states.get(s).at();
            var to = s + 1 < states.size() ? states.get(s + 1).at() : until;
            moving = moving.plus(Duration.between(from, to));
            GpsPoint previous = null;
            while (next < points.size() && !points.get(next).at().isAfter(to)) {
                var point = points.get(next++);
                if (point.at().isBefore(from)) {
                    continue;                               // recorded during the pause: not part of the activity
                }
                if (previous != null) {
                    metres += previous.metresTo(point);
                }
                previous = point;
            }
        }
        return new Stats((int) Math.round(metres), (int) moving.toSeconds(),
                (int) Duration.between(states.getFirst().at(), until).toSeconds());
    }
}
