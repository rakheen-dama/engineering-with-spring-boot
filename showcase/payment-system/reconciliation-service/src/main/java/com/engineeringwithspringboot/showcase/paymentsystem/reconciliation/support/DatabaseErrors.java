package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.support;

import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.CannotCreateTransactionException;

/** What a database error means to a caller, read from its SQLSTATE however Spring wrapped it. */
public final class DatabaseErrors {

    private static final String LOCK_NOT_AVAILABLE = "55P03";   // lock_timeout
    private static final String QUERY_CANCELED = "57014";       // statement_timeout

    private DatabaseErrors() {
    }

    /** The database answered, but not in time: a lock or a statement took longer than its timeout. */
    public static boolean tooSlow(Throwable error) {
        var state = sqlState(error);
        return state.equals(LOCK_NOT_AVAILABLE) || state.equals(QUERY_CANCELED);
    }

    /** Not reached, no connection free in the pool in time, shutting down, or gone in the middle of it. */
    public static boolean unavailable(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof CannotCreateTransactionException || cause instanceof DataAccessResourceFailureException
                    || cause instanceof SQLTransientConnectionException) {
                return true;
            }
        }
        var state = sqlState(error);
        return state.startsWith("08") || state.startsWith("57P") || state.startsWith("53");
    }

    private static String sqlState(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && sql.getSQLState() != null) {
                return sql.getSQLState();
            }
        }
        return "";
    }
}
