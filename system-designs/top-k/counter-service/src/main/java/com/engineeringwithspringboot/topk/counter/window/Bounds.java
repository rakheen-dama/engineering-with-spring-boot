package com.engineeringwithspringboot.topk.counter.window;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/** A window's [start, end). */
public record Bounds(Instant start, Instant end) {

    /** For JDBC: pgjdbc binds an OffsetDateTime as timestamptz. */
    public OffsetDateTime startParam() {
        return OffsetDateTime.ofInstant(start, ZoneOffset.UTC);
    }

    public OffsetDateTime endParam() {
        return OffsetDateTime.ofInstant(end, ZoneOffset.UTC);
    }
}
