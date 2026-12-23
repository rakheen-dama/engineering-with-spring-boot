package com.engineeringwithspringboot.strava.systemtests.support;

import static org.awaitility.Awaitility.await;

import com.zaxxer.hikari.HikariDataSource;
import java.sql.SQLException;
import java.time.Duration;

/**
 * Rows leaderboard-service's tables gave up so far, as Postgres counts them. A connection reports its counts late, so
 * a reading first has leaderboard-service's pool close its connections: a backend reports when it exits. The pool does it
 * itself: if they were ended from outside, it could hand out a dead one (it doesn't check those used a moment ago).
 */
public final class RowsRead {

    private RowsRead() {
    }

    public static long byLeaderboard(SystemUnderTest system) throws SQLException {
        new Events(system).awaitApplied();                  // or an event still being applied would read rows as well
        try (var connection = Infra.superuser("postgres"); var statement = connection.createStatement()) {
            var of = "FROM pg_stat_activity WHERE datname = '" + system.leaderboardDatabaseName() + "'";
            var before = "backend_start < now()";
            try (var rs = statement.executeQuery("SELECT now()")) {
                rs.next();
                before = "backend_start < '" + rs.getString(1) + "'";
            }
            var pool = system.bean(Service.LEADERBOARD, HikariDataSource.class).getHikariPoolMXBean();
            var query = "SELECT count(*) " + of + " AND " + before;
            await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(50)).until(() -> {
                // Every time: a connection the pool is still opening (it refills in the background) isn't in the pool
                // yet, so one eviction can miss it, and it would stay open.
                pool.softEvictConnections();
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
