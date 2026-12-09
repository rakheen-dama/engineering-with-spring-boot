package com.engineeringwithspringboot.postgres.connections;

import com.engineeringwithspringboot.postgres.PgBouncerProperties;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.SQLException;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.stereotype.Component;

/**
 * Episode 7b: the app keeps its pool, but the pool connects to PgBouncer, not to Postgres. In transaction
 * mode PgBouncer lends one of its few server connections for each transaction and takes it back at COMMIT,
 * so however many instances (and pools) there are, Postgres sees at most {@code default_pool_size} processes (docker/pgbouncer.ini).
 * The price: nothing session-scoped survives between transactions (plain {@code SET}, advisory locks held
 * across transactions, {@code LISTEN}). {@code SET LOCAL} is fine.
 */
@Component("pgbouncer")
class ThroughPgBouncer implements Connections, AutoCloseable {

    private final HikariDataSource pool;

    ThroughPgBouncer(PgBouncerProperties pgbouncer) {
        pool = DataSourceBuilder.create().type(HikariDataSource.class)
                .url(pgbouncer.url()).username(pgbouncer.username()).password(pgbouncer.password())
                .build();
        pool.setMaximumPoolSize(10);
        pool.setPoolName("pgbouncer");
    }

    @Override
    public <T> T with(Work<T> work) throws SQLException {
        try (var connection = pool.getConnection()) {
            return work.run(connection);
        }
    }

    @Override
    public void close() {
        pool.close();
    }
}
