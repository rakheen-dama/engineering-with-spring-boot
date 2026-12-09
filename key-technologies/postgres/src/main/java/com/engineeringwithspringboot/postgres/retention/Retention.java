package com.engineeringwithspringboot.postgres.retention;

import java.time.YearMonth;

/** Episode 8: keep recent events only. */
public interface Retention {

    /** The table the events live in. */
    String table();

    /** Removes every event created before the first day of {@code keepFrom}. */
    void removeBefore(YearMonth keepFrom);
}
