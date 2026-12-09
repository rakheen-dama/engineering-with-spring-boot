package com.engineeringwithspringboot.postgres.connections;

import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.stereotype.Component;

/**
 * Borrow one of a fixed set of open connections (HikariCP, {@code maximum-pool-size: 10}). A burst queues
 * in the app for a free connection, instead of becoming a burst of server processes. Many app instances
 * multiply the pools; that is when a pooler such as PgBouncer goes in front of Postgres.
 */
@Component("pooled")
class Pooled implements Connections {

    private final DataSource pool;

    Pooled(DataSource pool) {
        this.pool = pool;
    }

    @Override
    public <T> T with(Work<T> work) throws SQLException {
        try (var connection = pool.getConnection()) {
            return work.run(connection);
        }
    }
}
