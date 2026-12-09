package com.engineeringwithspringboot.postgres.db;

import java.sql.SQLException;

/**
 * The five-character code Postgres attaches to every error. Spring translates exceptions into its own
 * types; the code is still on the {@link SQLException} underneath.
 * See <a href="https://www.postgresql.org/docs/18/errcodes-appendix.html">Appendix A</a>.
 */
public final class SqlStates {

    public static final String FOREIGN_KEY_VIOLATION = "23503";
    public static final String SERIALIZATION_FAILURE = "40001";
    public static final String TOO_MANY_CONNECTIONS = "53300";

    /** The SQLSTATE of the first {@link SQLException} in the cause chain, or null. */
    public static String of(Throwable error) {
        for (var e = error; e != null; e = e.getCause()) {
            if (e instanceof SQLException sql && sql.getSQLState() != null) return sql.getSQLState();
        }
        return null;
    }

    private SqlStates() {
    }
}
