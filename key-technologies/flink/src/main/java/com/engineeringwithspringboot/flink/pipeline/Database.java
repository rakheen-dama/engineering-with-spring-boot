package com.engineeringwithspringboot.flink.pipeline;

import java.io.Serializable;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

/** How a Flink sink reaches Postgres. Serializable: it travels inside the job graph to the TaskManagers. */
public record Database(String url, String username, String password) implements Serializable {

    public Connection open() throws SQLException {
        return DriverManager.getConnection(url, username, password);
    }
}
