package com.engineeringwithspringboot.showcase.strava.activity.shards;

import com.engineeringwithspringboot.showcase.strava.activity.support.DatabaseErrors.Crowded;
import com.engineeringwithspringboot.showcase.strava.activity.support.Deadline;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import org.springframework.jdbc.datasource.DelegatingDataSource;

/**
 * A shard's pool, under the request's {@link Deadline}: no connection once there isn't a second left to wait for it, and one
 * that was given out never waits for Postgres longer than the request has left.
 * <p>
 * It also tells "our own connections are all taken" from "the database can't be reached": waiting in vain looks the same in
 * both cases. The sign is how many the pool has. It keeps all it may have, and when the database is gone, a connection that
 * fails its check is thrown away before the request gives up, and can't be replaced.
 */
final class ShardConnections extends DelegatingDataSource {

    static final long WAIT = 1_000;

    private final HikariDataSource pool;

    ShardConnections(HikariDataSource pool) {
        super(pool);
        this.pool = pool;
    }

    @Override
    public Connection getConnection() throws SQLException {
        if (Deadline.millisLeft() < WAIT) {
            throw new Crowded();
        }
        try {
            var connection = pool.getConnection();
            connection.setNetworkTimeout(Runnable::run, (int) Deadline.millisLeft());       // the pool sets it back
            return connection;
        } catch (SQLTransientConnectionException e) {
            throw complete() ? new Crowded() : e;
        }
    }

    /** Every connection it may have is open: the database is there. */
    private boolean complete() {
        var state = pool.getHikariPoolMXBean();
        return state != null && state.getTotalConnections() >= pool.getMaximumPoolSize();
    }

    /** Complete, and somebody would have to wait for a connection. */
    boolean crowded() {
        var state = pool.getHikariPoolMXBean();
        return complete() && (state.getIdleConnections() == 0 || state.getThreadsAwaitingConnection() > 0);
    }
}
