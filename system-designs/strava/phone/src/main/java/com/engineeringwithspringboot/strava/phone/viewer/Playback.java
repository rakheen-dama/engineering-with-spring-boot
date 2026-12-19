package com.engineeringwithspringboot.strava.phone.viewer;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Episode 8b: a friend's screen. Points come in with each poll; the screen asks many times a second where to draw. */
public interface Playback {

    record Point(double lat, double lon, Instant at) {
    }

    void received(List<Point> points);

    /** Where the athlete is drawn at {@code now}; empty before there is anything to draw. */
    Optional<Point> at(Instant now);
}
