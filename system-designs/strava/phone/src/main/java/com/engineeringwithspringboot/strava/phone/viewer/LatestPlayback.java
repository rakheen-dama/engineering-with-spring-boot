package com.engineeringwithspringboot.strava.phone.viewer;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Episode 8b's ❌ option: draw the newest point there is. As fresh as it can be; the athlete stands still for five
 * seconds, jumps fifteen metres, and stands still again.
 */
public class LatestPlayback implements Playback {

    private Point newest;

    @Override
    public void received(List<Point> points) {
        for (var p : points) {
            if (newest == null || p.at().isAfter(newest.at())) {
                newest = p;
            }
        }
    }

    @Override
    public Optional<Point> at(Instant now) {
        return Optional.ofNullable(newest);
    }
}
