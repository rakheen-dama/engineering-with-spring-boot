package com.engineeringwithspringboot.topk.systemtests.support;

import java.sql.SQLException;
import java.time.Duration;

import static org.awaitility.Awaitility.await;

/**
 * What Postgres reports about counter-service's shards. Its statistics are per backend and published late (an idle
 * backend flushes its counts within about 10 s), so a reading waits until it stops moving.
 */
public final class PgStats {

    /** The tables that hold counts: hypertable chunks of the hour and minute rows, and the plain rollup tables. */
    private static final String ROWS_WRITTEN = """
            SELECT coalesce(sum(n_tup_ins + n_tup_upd), 0) FROM pg_stat_user_tables s
            WHERE s.relname IN ('views_by_hour', 'views_by_minute', 'views_by_day', 'views_by_month', 'views_total',
                                'views_last_hour')
               OR (s.schemaname, s.relname) IN (SELECT chunk_schema, chunk_name FROM timescaledb_information.chunks
                                                WHERE hypertable_name IN ('views_by_hour', 'views_by_minute'))""";

    private PgStats() {
    }

    /** Rows inserted or updated in counting tables, over every shard, once the number has reached {@code atLeast}. */
    public static long rowsWritten(SystemUnderTest system, long atLeast) {
        return await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(500))
                .until(() -> sum(system), n -> n >= atLeast);
    }

    private static long sum(SystemUnderTest system) throws SQLException {
        long total = 0;
        for (int i = 0; i < system.shards(); i++) {
            try (var connection = system.shard(i); var statement = connection.createStatement();
                 var rs = statement.executeQuery(ROWS_WRITTEN)) {
                rs.next();
                total += rs.getLong(1);
            }
        }
        return total;
    }
}
