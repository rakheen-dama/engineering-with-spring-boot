package com.engineeringwithspringboot.strava.systemtests.support;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A clock the test moves, handed to activity-service and leaderboard-service as their {@link InstantSource}:
 * which months are old enough to archive, which days are "the last 7". A phone's times come with each call.
 */
public final class TestClock implements InstantSource {

    private final AtomicReference<Instant> now;

    public TestClock(Instant start) {
        this.now = new AtomicReference<>(start);
    }

    @Override
    public Instant instant() {
        return now.get();
    }

    public Instant set(Instant to) {
        now.set(to);
        return to;
    }

    public Instant advance(Duration by) {
        return now.updateAndGet(t -> t.plus(by));
    }
}
