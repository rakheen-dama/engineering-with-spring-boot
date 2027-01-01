package com.engineeringwithspringboot.showcase.topk.toptitles.support;

import java.time.Duration;

/** Until when a request must have what it needs. */
public record Deadline(long at) {

    public static Deadline in(Duration time) {
        return new Deadline(System.nanoTime() + time.toNanos());
    }

    /** Zero once it has passed. */
    public Duration left() {
        return Duration.ofNanos(Math.max(0, at - System.nanoTime()));
    }

    public boolean passed() {
        return left().isZero();
    }
}
