package com.engineeringwithspringboot.digitalwallet.systemtests.support;

import java.sql.SQLException;

/** What Postgres itself reports, read as the superuser. */
public final class Db {

    private Db() {
    }

    /** Sessions of {@code database} waiting for a lock right now (a row lock another transaction holds). */
    public static int lockWaiters(String database) {
        try (var connection = Infra.superuser(); var statement = connection.prepareStatement(
                "SELECT count(*) FROM pg_stat_activity WHERE datname = ? AND wait_event_type = 'Lock'")) {
            statement.setString(1, database);
            var rs = statement.executeQuery();
            rs.next();
            return rs.getInt(1);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Runs one statement in {@code database} as the superuser; returns the first column of the first row, or null. */
    public static String query(String database, String sql) {
        try (var connection = Infra.superuser(database); var statement = connection.createStatement()) {
            var hasRows = statement.execute(sql);
            if (!hasRows) {
                return null;
            }
            var rs = statement.getResultSet();
            return rs.next() ? rs.getString(1) : null;
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
