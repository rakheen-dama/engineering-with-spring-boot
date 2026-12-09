package com.engineeringwithspringboot.timescaledb.db;

import java.time.OffsetDateTime;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Refreshes continuous aggregates: what a refresh policy's job does on its schedule. The procedure commits on its
 * own (it runs in several transactions), so it must not be called inside one.
 */
@Component
public class Rollups {

    private final JdbcClient jdbc;

    Rollups(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Recomputes the buckets in [from, to) from the rows below. A null bound means "from the start" / "to the end". */
    public void refresh(String aggregate, OffsetDateTime from, OffsetDateTime to) {
        jdbc.sql("CALL refresh_continuous_aggregate(?::regclass, ?::timestamptz, ?::timestamptz)")
                .param(aggregate).param(from).param(to).update();
    }
}
