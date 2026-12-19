package com.engineeringwithspringboot.strava.activity.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * One entry of an activity's log: what the athlete pressed, and when by the phone's clock. Never the server's: a run
 * recorded offline on Monday may arrive on Thursday.
 */
public record StateChange(State state, Instant at) {

    public enum State { STARTED, PAUSED, COMPLETE }

    public StateChange {
        if (state == null || at == null) {
            throw new IllegalArgumentException("a state change needs state and at");
        }
        // As exact as the route's times (RouteCodec): a finer start would come after its own first point.
        at = at.truncatedTo(ChronoUnit.MILLIS);
    }

    /** A finished log: it starts, it ends, and time doesn't run backwards. */
    public static void validate(List<StateChange> states) {
        if (states == null || states.size() < 2 || states.getFirst().state != State.STARTED
                || states.getLast().state != State.COMPLETE) {
            throw new IllegalArgumentException("states must begin with STARTED and end with COMPLETE");
        }
        for (int i = 1; i < states.size(); i++) {
            if (states.get(i).at.isBefore(states.get(i - 1).at)) {
                throw new IllegalArgumentException("states must be in time order");
            }
            if (i < states.size() - 1 && states.get(i).state == State.COMPLETE) {
                throw new IllegalArgumentException("nothing follows COMPLETE");
            }
        }
    }
}
