package com.engineeringwithspringboot.showcase.digitalwallet.notification.support;

import javax.sql.DataSource;
import org.springframework.boot.health.contributor.AbstractHealthIndicator;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.jdbc.health.DataSourceHealthIndicator;
import org.springframework.stereotype.Component;

/**
 * Readiness' {@code db} part, in place of Spring Boot's. Boot's takes a connection from the pool and waits for it; in
 * a rush that wait says nothing about the database. While every connection is in use the database is answering, so
 * that is UP, without queueing.
 */
@Component("dbHealthIndicator")
class DatabaseHealth extends AbstractHealthIndicator {

    private final ConnectionPool pool;
    private final DataSourceHealthIndicator database;

    DatabaseHealth(ConnectionPool pool, DataSource dataSource) {
        super("the database doesn't answer");
        this.pool = pool;
        this.database = new DataSourceHealthIndicator(dataSource);
    }

    @Override
    protected void doHealthCheck(Health.Builder builder) {
        if (pool.crowded()) {
            builder.up().withDetail("pool", "every connection is in use");
            return;
        }
        var health = database.health();
        builder.status(pool.crowded() ? Status.UP : health.getStatus())
                .withDetails(health.getDetails());
    }
}
