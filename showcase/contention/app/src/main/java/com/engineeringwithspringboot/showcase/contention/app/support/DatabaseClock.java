package com.engineeringwithspringboot.showcase.contention.app.support;

import java.time.Instant;
import java.time.OffsetDateTime;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The one clock holds are judged by: the database's, the same for every instance. It is {@code clock_timestamp()},
 * the time now, not {@code now()}, which is the time the transaction began: a request that waited for a lock must not
 * judge a hold by a time from before the wait (see {@link LockOrder}).
 */
@Component
public class DatabaseClock {

    private final JdbcClient jdbc;

    DatabaseClock(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Instant read() {
        return jdbc.sql("SELECT clock_timestamp()").query(OffsetDateTime.class).single().toInstant();
    }
}
