package com.engineeringwithspringboot.showcase.uber.ride.support;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.core.NestedRuntimeException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Readiness' {@code db}, in place of Spring Boot's. A database whose connections are all in use is answering, so it isn't asked:
 * the question would wait in line, which says nothing about the database.
 */
@Component("dbHealthIndicator")
class DatabaseHealth implements HealthIndicator {

    private final JdbcClient db;
    private final ConnectionPool pool;

    DatabaseHealth(JdbcClient db, ConnectionPool pool) {
        this.db = db;
        this.pool = pool;
    }

    @Override
    public Health health() {
        if (pool.crowded()) {
            return Health.up().build();
        }
        try {
            db.sql("SELECT 1").query(Integer.class).single();
            return Health.up().build();
        } catch (NestedRuntimeException e) {
            return DatabaseErrors.tooSlow(e) ? Health.up().build() : Health.down().build();
        }
    }
}
