package com.engineeringwithspringboot.datamodeling.db;

import java.sql.SQLException;
import org.springframework.dao.DataAccessException;

/** The SQLSTATE Postgres gave for a failure, e.g. 23503 foreign_key_violation; empty if there isn't one. */
public final class SqlState {

    public static final String FOREIGN_KEY_VIOLATION = "23503";
    public static final String CHECK_VIOLATION = "23514";
    public static final String DUPLICATE_DATABASE = "42P04";

    private SqlState() {
    }

    public static String of(DataAccessException e) {
        return e.getMostSpecificCause() instanceof SQLException sql && sql.getSQLState() != null ? sql.getSQLState() : "";
    }
}
