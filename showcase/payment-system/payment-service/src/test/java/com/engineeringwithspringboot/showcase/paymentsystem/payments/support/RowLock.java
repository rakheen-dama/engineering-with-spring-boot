package com.engineeringwithspringboot.showcase.paymentsystem.payments.support;

import static org.awaitility.Awaitility.await;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;

/**
 * Holds a payment's row, so that requests for it pile up at the point where they change it. Let go, they all go on from
 * there at once: the race a busy moment makes by chance, made on purpose.
 */
public final class RowLock implements AutoCloseable {

    private final Connection connection;

    private RowLock(Connection connection) {
        this.connection = connection;
    }

    public static RowLock on(String table, String id) throws SQLException {
        var connection = Postgres.admin("payments");
        connection.setAutoCommit(false);
        try (var select = connection.prepareStatement("SELECT 1 FROM " + table + " WHERE id = ? FOR UPDATE")) {
            select.setString(1, id);
            select.executeQuery().next();
        }
        return new RowLock(connection);
    }

    /** Until {@code n} sessions of the service wait for a lock. */
    public void awaitWaiting(int n) {
        await().pollInterval(Duration.ofMillis(20)).atMost(Duration.ofSeconds(2)).until(() -> {
            try (var statement = connection.createStatement(); var row = statement.executeQuery("""
                    SELECT count(*) FROM pg_stat_activity
                    WHERE datname = 'payments' AND usename = 'payments' AND wait_event_type = 'Lock'""")) {
                row.next();
                return row.getInt(1) >= n;
            }
        });
    }

    @Override
    public void close() throws SQLException {
        connection.commit();
        connection.close();
    }
}
