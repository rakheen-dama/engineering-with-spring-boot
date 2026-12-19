package com.engineeringwithspringboot.strava.phone.recording;

import java.time.Instant;

/** A button the athlete pressed, and when. */
public record StateChange(State state, Instant at) {

    public enum State { STARTED, PAUSED, COMPLETE }
}
