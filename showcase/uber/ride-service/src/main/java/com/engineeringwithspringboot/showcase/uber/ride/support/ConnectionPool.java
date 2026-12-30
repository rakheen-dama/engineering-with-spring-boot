package com.engineeringwithspringboot.showcase.uber.ride.support;

import com.engineeringwithspringboot.showcase.uber.ride.support.DatabaseErrors.Crowded;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import org.springframework.jdbc.datasource.DelegatingDataSource;

/**
 * The pool, under the request's {@link Deadline}. A connection that was given out waits {@link #ANSWER} for the database and no
 * longer: one that stands still keeps its connections open, and nothing else would end the waiting before the gateway does.
 * <p>
 * It also tells "our own connections are all taken" from "the database can't be reached": waiting in vain looks the same in
 * both cases. The sign is how many the pool has. It keeps all it may have, and when the database is gone, a connection that
 * fails its check is thrown away before the request gives up, and can't be replaced.
 */
public final class ConnectionPool extends DelegatingDataSource implements AutoCloseable {

    /** What contracts/README.md, "Timeouts", gives an answer of the database, in ms. */
    static final long ANSWER = 3_500;
    /** How long a request waits for a free connection, in ms; with less left it gets none. */
    public static final long WAIT = 1_000;

    private final HikariDataSource pool;

    ConnectionPool(HikariDataSource pool) {
        super(pool);
        this.pool = pool;
    }

    /** How long the database may take now. */
    static long millisLeft() {
        return Math.min(ANSWER, Deadline.millisLeft());
    }

    @Override
    public Connection getConnection() throws SQLException {
        if (Deadline.millisLeft() < WAIT) {
            throw new Crowded();
        }
        try {
            return limited(pool.getConnection());
        } catch (SQLTransientConnectionException e) {
            throw complete() ? new Crowded() : e;
        }
    }

    private static Connection limited(Connection connection) throws SQLException {
        try {
            connection.setNetworkTimeout(Runnable::run, (int) millisLeft());           // the pool sets it back
            return connection;
        } catch (SQLException | RuntimeException e) {
            connection.close();
            throw e;
        }
    }

    /** All taken: whoever asks now has to wait. */
    boolean crowded() {
        return complete() && pool.getHikariPoolMXBean().getIdleConnections() == 0;
    }

    private boolean complete() {
        var state = pool.getHikariPoolMXBean();
        return state != null && state.getTotalConnections() >= pool.getMaximumPoolSize();
    }

    @Override
    public void close() {
        pool.close();
    }
}
