package com.engineeringwithspringboot.strava.phone.recording;

import com.engineeringwithspringboot.strava.phone.recording.StateChange.State;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * One activity on the phone. Its id is made here (a UUIDv7), so it has an identity before any server has heard of it.
 * The athlete sees distance and time from here too: right up to the last second, with or without a network.
 */
public final class Recording {

    private final UUID id;
    private final String athleteId;
    private final String type;
    private final boolean shared;
    private final List<StateChange> states = new ArrayList<>();
    private final List<GpsPoint> points = new ArrayList<>();
    private double metres;
    private GpsPoint previous;         // in the current segment: a pause starts a new one
    private int confirmed;             // points the server has said it has
    private UUID serverId;             // only with phone.sync=append, where the server makes its own id

    public Recording(UUID id, String athleteId, String type, boolean shared) {
        this.id = id;
        this.athleteId = athleteId;
        this.type = type;
        this.shared = shared;
    }

    public void add(StateChange change) {
        states.add(change);
        previous = null;
    }

    public void add(GpsPoint point) {
        if (previous != null) {
            metres += previous.metresTo(point);
        }
        previous = point;
        points.add(point);
    }

    public State state() {
        return states.getLast().state();
    }

    public boolean finished() {
        return state() == State.COMPLETE;
    }

    public int distanceMeters() {
        return (int) Math.round(metres);
    }

    /** Time in motion up to {@code now}, pauses left out. */
    public int movingSeconds(Instant now) {
        var moving = Duration.ZERO;
        for (int i = 0; i < states.size(); i++) {
            if (states.get(i).state() == State.STARTED) {
                moving = moving.plus(Duration.between(states.get(i).at(),
                        i + 1 < states.size() ? states.get(i + 1).at() : now));
            }
        }
        return (int) moving.toSeconds();
    }

    public UUID id() {
        return id;
    }

    public String athleteId() {
        return athleteId;
    }

    public String type() {
        return type;
    }

    public boolean shared() {
        return shared;
    }

    public List<StateChange> states() {
        return Collections.unmodifiableList(states);
    }

    public List<GpsPoint> points() {
        return Collections.unmodifiableList(points);
    }

    public int confirmed() {
        return confirmed;
    }

    public void confirmed(int points) {
        this.confirmed = points;
    }

    public UUID serverId() {
        return serverId;
    }

    public void serverId(UUID serverId) {
        this.serverId = serverId;
    }
}
