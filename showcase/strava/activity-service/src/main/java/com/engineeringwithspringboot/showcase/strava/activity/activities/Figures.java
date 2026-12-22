package com.engineeringwithspringboot.showcase.strava.activity.activities;

import com.engineeringwithspringboot.showcase.strava.activity.activities.StateChange.State;
import com.engineeringwithspringboot.showcase.strava.activity.routes.Points;
import java.util.List;

/**
 * Distance and time (contracts/recording.md, "Figures"). What was pressed cuts the activity into parts, each from a STARTED to
 * the next change. Moving time is their sum, and distance only joins points of the same part. The phones compute the same.
 */
record Figures(long distanceMeters, int movingSeconds, int elapsedSeconds) {

    /** @param states a whole log, up to COMPLETE */
    static Figures of(Points points, List<StateChange> states) {
        double metres = 0;
        long moving = 0;
        int next = 0;                                       // the first point not looked at yet
        for (int s = 0; s < states.size() - 1; s++) {
            if (states.get(s).state() != State.STARTED) {
                continue;
            }
            long from = states.get(s).at().toEpochMilli();
            long to = states.get(s + 1).at().toEpochMilli();
            moving += to - from;
            while (next < points.size() && points.at()[next] < from) {
                next++;                                     // recorded during the pause: not part of the activity
            }
            int first = next;
            while (next < points.size() && points.at()[next] <= to) {
                if (next > first) {
                    metres += points.metres(next - 1, next);
                }
                next++;
            }
        }
        long elapsed = states.getLast().at().toEpochMilli() - states.getFirst().at().toEpochMilli();
        return new Figures(Math.round(metres), (int) (moving / 1_000), (int) (elapsed / 1_000));
    }
}
