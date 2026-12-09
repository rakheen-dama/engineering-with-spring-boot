package com.engineeringwithspringboot.postgres.connections;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * Episode 7: how a request gets a connection to Postgres. Every connection is a server process of its own
 * (forked by the postmaster), and {@code max_connections} caps how many may exist at once.
 */
public interface Connections {

    @FunctionalInterface
    interface Work<T> {
        T run(Connection connection) throws SQLException;
    }

    <T> T with(Work<T> work) throws SQLException;
}
