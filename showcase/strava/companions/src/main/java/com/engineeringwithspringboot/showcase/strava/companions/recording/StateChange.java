package com.engineeringwithspringboot.showcase.strava.companions.recording;

import java.time.Instant;

/** A button, and when it was pressed. */
public record StateChange(State state, Instant at) {

    public enum State { STARTED, PAUSED, COMPLETE }
}
