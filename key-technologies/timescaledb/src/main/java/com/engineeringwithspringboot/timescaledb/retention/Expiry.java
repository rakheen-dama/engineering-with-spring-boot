package com.engineeringwithspringboot.timescaledb.retention;

import java.time.OffsetDateTime;

/** Episode 7: keep recent samples only. */
public interface Expiry {

    String table();

    /** Removes the samples older than {@code cutoff}. */
    void expire(OffsetDateTime cutoff);
}
