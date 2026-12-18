package com.engineeringwithspringboot.showcase.contention.app.support;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/** What the JDBC driver wants to be given. */
public final class Sql {

    private Sql() {
    }

    /** The driver takes a {@code timestamptz} as an OffsetDateTime, not as an Instant. */
    public static OffsetDateTime at(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
