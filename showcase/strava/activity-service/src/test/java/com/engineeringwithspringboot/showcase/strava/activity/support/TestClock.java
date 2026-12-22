package com.engineeringwithspringboot.showcase.strava.activity.support;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;

/** The server's clock, which goes as usual until a test sets it. */
public final class TestClock implements InstantSource {

    private volatile Instant fixed;

    public void set(Instant now) {
        fixed = now;
    }

    public void advance(Duration by) {
        fixed = instant().plus(by);
    }

    public void real() {
        fixed = null;
    }

    @Override
    public Instant instant() {
        var now = fixed;
        return now == null ? Instant.now() : now;
    }
}
