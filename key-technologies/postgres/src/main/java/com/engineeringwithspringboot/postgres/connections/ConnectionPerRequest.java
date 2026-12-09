package com.engineeringwithspringboot.postgres.connections;

import java.sql.DriverManager;
import java.sql.SQLException;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.stereotype.Component;

/**
 * ❌ Open a connection for the request, close it afterwards. Each one makes Postgres fork a process and
 * authenticate; under a burst there is one process per in-flight request. Past {@code max_connections},
 * Postgres refuses the next one: SQLSTATE 53300, "sorry, too many clients already".
 */
@Component("connection-per-request")
class ConnectionPerRequest implements Connections {

    private final JdbcConnectionDetails database;

    ConnectionPerRequest(JdbcConnectionDetails database) {
        this.database = database;
    }

    @Override
    public <T> T with(Work<T> work) throws SQLException {
        try (var connection = DriverManager.getConnection(database.getJdbcUrl(), database.getUsername(), database.getPassword())) {
            return work.run(connection);
        }
    }
}
