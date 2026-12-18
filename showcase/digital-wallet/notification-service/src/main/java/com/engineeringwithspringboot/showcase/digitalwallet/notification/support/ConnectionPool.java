package com.engineeringwithspringboot.showcase.digitalwallet.notification.support;

import com.zaxxer.hikari.HikariDataSource;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.stereotype.Component;

/**
 * Tells "our own connections are all taken" from "the database can't be reached": a request that waits in vain for a
 * connection looks the same in both cases. The sign is how many the pool has. It keeps all it may have, and when the
 * database is gone, a connection that fails its check is thrown away before the request gives up, and can't be
 * replaced. (How many are idle says little: one on its way to the next in the queue counts as idle for a moment. And a
 * database that hangs while every connection is in use looks complete until those calls time out, 10 s.)
 */
@Component
public class ConnectionPool {

    private final HikariDataSource pool;

    ConnectionPool(DataSource dataSource) throws SQLException {
        this.pool = dataSource.unwrap(HikariDataSource.class);
    }

    /** Every connection it may have is open: the database is there. */
    public boolean complete() {
        var state = pool.getHikariPoolMXBean();
        return state != null && state.getTotalConnections() >= pool.getMaximumPoolSize();
    }

    /** Complete, and somebody would have to wait for a connection. */
    public boolean crowded() {
        var state = pool.getHikariPoolMXBean();
        return complete() && (state.getIdleConnections() == 0 || state.getThreadsAwaitingConnection() > 0);
    }
}
