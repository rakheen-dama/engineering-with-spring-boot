package com.engineeringwithspringboot.showcase.strava.companions.recording;

import com.engineeringwithspringboot.showcase.strava.companions.recording.StateChange.State;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * One activity on the phone, and the rules of contracts/recording.md: which positions are taken, when a button counts, how far
 * and how long. One thread records while others read.
 */
public final class Recording {

    /** Less than this after the last point, a position isn't taken. */
    private static final long CLOSEST_MILLIS = 1_000;

    private final UUID id;
    private final String athleteId;
    private final Type type;
    private final boolean shared;
    private final List<StateChange> states = new ArrayList<>();
    private final List<Point> points = new ArrayList<>();
    private Point previous;            // in this part of the way: a pause ends one
    private double metres;

    public Recording(UUID id, String athleteId, Type type, boolean shared, Instant start) {
        this.id = id;
        this.athleteId = athleteId;
        this.type = type;
        this.shared = shared;
        states.add(new StateChange(State.STARTED, start.truncatedTo(ChronoUnit.MILLIS)));
    }

    /** Whether the position was taken. */
    public synchronized boolean take(Point point) {
        if (state() != State.STARTED || point.at() < states.getLast().at().toEpochMilli()
                || !points.isEmpty() && point.at() < points.getLast().at() + CLOSEST_MILLIS) {
            return false;
        }
        if (previous != null) {
            metres += previous.metresTo(point);
        }
        previous = point;
        points.add(point);
        return true;
    }

    /**
     * Never earlier than what was recorded before, so a clock that was set back can't turn the order round. A button that
     * means nothing now does nothing.
     *
     * @return whether it did something
     */
    public synchronized boolean press(State button, Instant at) {
        var now = state();
        if (button == now || now == State.COMPLETE) {
            return false;
        }
        var time = at.truncatedTo(ChronoUnit.MILLIS);
        states.add(new StateChange(button, time.isBefore(lastEntry()) ? lastEntry() : time));
        previous = null;
        return true;
    }

    public synchronized State state() {
        return states.getLast().state();
    }

    /** When the last point or button was. */
    public synchronized Instant lastEntry() {
        var button = states.getLast().at();
        var point = points.isEmpty() ? button : Instant.ofEpochMilli(points.getLast().at());
        return point.isAfter(button) ? point : button;
    }

    public synchronized int distanceMeters() {
        return (int) Math.round(metres);
    }

    /** Time in motion up to {@code now}, pauses left out. */
    public synchronized int movingSeconds(Instant now) {
        long millis = 0;
        for (int i = 0; i < states.size(); i++) {
            if (states.get(i).state() == State.STARTED) {
                var end = i + 1 < states.size() ? states.get(i + 1).at() : now;
                millis += Math.max(0, end.toEpochMilli() - states.get(i).at().toEpochMilli());
            }
        }
        return (int) (millis / 1000);
    }

    public synchronized List<StateChange> states() {
        return List.copyOf(states);
    }

    public synchronized int size() {
        return points.size();
    }

    /** The points from position {@code from} up to {@code to}. */
    public synchronized List<Point> points(int from, int to) {
        return List.copyOf(points.subList(from, to));
    }

    public UUID id() {
        return id;
    }

    public String athleteId() {
        return athleteId;
    }

    public Type type() {
        return type;
    }

    public boolean shared() {
        return shared;
    }
}
