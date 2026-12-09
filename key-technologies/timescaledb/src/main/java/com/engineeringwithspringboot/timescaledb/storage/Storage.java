package com.engineeringwithspringboot.timescaledb.storage;

import java.time.OffsetDateTime;

/** Episode 2: how a chunk is kept once no one writes to it any more. */
public interface Storage {

    String table();

    /** Done with the chunks older than {@code olderThan}: lay them out for reading. */
    void seal(OffsetDateTime olderThan);
}
