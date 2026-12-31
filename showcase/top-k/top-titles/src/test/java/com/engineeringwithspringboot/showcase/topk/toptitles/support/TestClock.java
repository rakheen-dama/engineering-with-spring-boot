package com.engineeringwithspringboot.showcase.topk.toptitles.support;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;

/** The time a test wants. */
public final class TestClock implements InstantSource {

    private volatile Instant now;

    public TestClock(String now) {
        this.now = Instant.parse(now);
    }

    @Override
    public Instant instant() {
        return now;
    }

    public void advance(Duration by) {
        now = now.plus(by);
    }
}
