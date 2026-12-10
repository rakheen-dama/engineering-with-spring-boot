package com.engineeringwithspringboot.apidesign.support;

import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * SQL statements Postgres ran, as {@code pg_stat_statements} counts them (calls per normalised statement).
 * Tests run one at a time, so between {@link #reset()} and {@link #count} only the request under test runs.
 */
public class Statements {

    private final JdbcClient jdbc;

    public Statements(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void reset() {
        jdbc.sql("SELECT pg_stat_statements_reset()").query(Object.class).single();
    }

    /** Statements that read any of {@code tables} ({@code FROM <table>}) since the last reset. */
    public long reading(String... tables) {
        return jdbc.sql("""
                SELECT coalesce(sum(calls), 0) FROM pg_stat_statements
                WHERE dbid = (SELECT oid FROM pg_database WHERE datname = current_database())
                  AND query NOT ILIKE '%pg_stat_statements%'
                  AND query ~* ?
                """).param("\\mfrom\\s+(" + String.join("|", tables) + ")\\M").query(Long.class).single();
    }
}
