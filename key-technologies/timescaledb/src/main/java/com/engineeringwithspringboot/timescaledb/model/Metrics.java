package com.engineeringwithspringboot.timescaledb.model;

import com.engineeringwithspringboot.timescaledb.db.Query;
import java.time.OffsetDateTime;

/** Episode 1: where the cpu measurement lives. Both strategies answer the same SQL; only the table differs. */
public interface Metrics {

    String table();

    /** Average usage per host over [from, to). */
    default Query hostAverages(OffsetDateTime from, OffsetDateTime to) {
        return Query.of("""
                SELECT host, avg(usage) AS usage FROM %s
                WHERE time >= ? AND time < ?
                GROUP BY host ORDER BY host
                """.formatted(table()), from, to);
    }
}
