package com.engineeringwithspringboot.timescaledb.retention;

import java.time.OffsetDateTime;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * ❌ DELETE, as on any Postgres table. Every old row is marked dead and logged to the WAL, the chunks keep their
 * size until VACUUM, and even then the space only becomes reusable inside them.
 */
@Component("delete-rows")
class DeleteRows implements Expiry {

    private final JdbcClient jdbc;

    DeleteRows(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String table() {
        return "cpu_delete";
    }

    @Override
    public void expire(OffsetDateTime cutoff) {
        jdbc.sql("DELETE FROM cpu_delete WHERE time < ?").param(cutoff).update();
    }
}
