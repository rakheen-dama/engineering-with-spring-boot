package com.engineeringwithspringboot.strava.phone.viewer;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Episode 8b's fix: show where the athlete was a few seconds ago. By then the points before and after that moment are
 * both here, and the way between them can be drawn. The delay has to cover the time between two points, the time a
 * point takes to arrive, and the time until the next poll fetches it; past that, the screen stands still.
 */
public class BufferedPlayback implements Playback {

    private final Duration delay;
    private final TreeMap<Instant, Point> points = new TreeMap<>();

    public BufferedPlayback(Duration delay) {
        this.delay = delay;
    }

    @Override
    public void received(List<Point> received) {
        received.forEach(p -> points.put(p.at(), p));
    }

    @Override
    public Optional<Point> at(Instant now) {
        var shown = now.minus(delay);
        var before = points.floorEntry(shown);
        if (before == null) {
            return Optional.empty();
        }
        points.headMap(before.getKey()).clear();               // drawn already
        var after = points.higherEntry(shown);
        if (after == null) {
            return Optional.of(before.getValue());
        }
        var from = before.getValue();
        var to = after.getValue();
        double part = (double) Duration.between(from.at(), shown).toMillis()
                / Duration.between(from.at(), to.at()).toMillis();
        return Optional.of(new Point(from.lat() + part * (to.lat() - from.lat()),
                from.lon() + part * (to.lon() - from.lon()), shown));
    }
}
