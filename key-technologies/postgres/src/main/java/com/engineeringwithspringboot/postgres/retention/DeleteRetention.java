package com.engineeringwithspringboot.postgres.retention;

import java.time.YearMonth;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * ❌ One table, and a DELETE. Postgres does not remove a row in place: it marks each row version dead, and
 * writes WAL for every one (plus whole pages, the first time each is touched after a checkpoint). The table
 * and its index stay as big as before: VACUUM later makes the space reusable inside the table, but the
 * oldest month sits at the start of the files, so it is not given back.
 */
@Component("delete-retention")
class DeleteRetention implements Retention {

    private final JdbcClient jdbc;

    DeleteRetention(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String table() {
        return "events_single";
    }

    @Override
    public void removeBefore(YearMonth keepFrom) {
        jdbc.sql("DELETE FROM events_single WHERE created_at < ?").param(EventsData.start(keepFrom)).update();
    }
}
