package com.engineeringwithspringboot.topk.systemtests.support;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A clock the test moves, handed to view-ingest, counter-service and topk-service as their {@link InstantSource}:
 * which hour is "the last hour", and when a view arrives. Views carry their own simulated {@code viewedAt}.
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
