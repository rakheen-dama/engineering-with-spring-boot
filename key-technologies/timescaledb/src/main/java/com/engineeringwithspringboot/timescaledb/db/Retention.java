package com.engineeringwithspringboot.timescaledb.db;

import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Drops a hypertable's chunks older than a cut-off: what a retention policy's job does on its schedule. */
@Component
public class Retention {

    private final JdbcClient jdbc;

    Retention(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Only chunks whose whole range ends at or before {@code olderThan}. Returns the chunks dropped. */
    public List<String> dropChunks(String hypertable, OffsetDateTime olderThan) {
        return jdbc.sql("SELECT drop_chunks(?::regclass, older_than => ?)::text")
                .param(hypertable).param(olderThan).query(String.class).list();
    }
}
