package com.engineeringwithspringboot.showcase.topk.loancounter.support;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;

/** loan-counter's clock, moved by the test. */
public final class TestClock implements InstantSource {

    private volatile Instant now;

    public TestClock(String now) {
        this.now = Instant.parse(now);
    }

    @Override
    public Instant instant() {
        return now;
    }

    public void set(Instant to) {
        now = to;
    }

    public void forward(Duration by) {
        now = now.plus(by);
    }
}
