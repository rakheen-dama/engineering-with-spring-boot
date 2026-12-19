package com.engineeringwithspringboot.strava.systemtests.support;

import static org.awaitility.Awaitility.await;

import java.sql.SQLException;
import java.time.Duration;

/**
 * Rows leaderboard-service's tables gave up so far, as Postgres counts them. A connection reports its counts late, so
 * a reading first ends leaderboard-service's connections (its pool opens new ones): a backend reports when it exits.
 */
public final class RowsRead {

    private RowsRead() {
    }

    public static long byLeaderboard(SystemUnderTest system) throws SQLException {
        try (var connection = Infra.superuser("postgres"); var statement = connection.createStatement()) {
            var of = "FROM pg_stat_activity WHERE datname = '" + system.leaderboardDatabaseName() + "'";
            var before = "backend_start < now()";
            try (var rs = statement.executeQuery("SELECT now()")) {
                rs.next();
                before = "backend_start < '" + rs.getString(1) + "'";
            }
            statement.execute("SELECT pg_terminate_backend(pid) " + of + " AND " + before);
            var query = "SELECT count(*) " + of + " AND " + before;
            await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(50)).until(() -> {
                try (var rs = statement.executeQuery(query)) {
                    rs.next();
                    return rs.getLong(1) == 0;
                }
            });
        }
        try (var connection = system.leaderboardDatabase(); var statement = connection.createStatement();
             var rs = statement.executeQuery("""
                     SELECT sum(seq_tup_read + coalesce(idx_tup_fetch, 0)) FROM pg_stat_user_tables
                     WHERE relname IN ('efforts', 'nightly_totals')""")) {
            rs.next();
            return rs.getLong(1);
        }
    }
}
