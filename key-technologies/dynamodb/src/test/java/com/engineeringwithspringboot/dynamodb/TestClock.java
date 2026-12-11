package com.engineeringwithspringboot.dynamodb;

import java.time.Instant;
import java.time.InstantSource;

/**
 * Test-only: a clock that can be stopped. Two writes "in the same millisecond" are then two writes, not a
 * race the test hopes to win. Every test that freezes it releases it afterwards.
 */
public class TestClock implements InstantSource {

    private volatile Instant frozen;

    @Override
    public Instant instant() {
        var at = frozen;
        return at != null ? at : Instant.now();
    }

    public void freeze(Instant at) {
        frozen = at;
    }

    public void release() {
        frozen = null;
    }
}
