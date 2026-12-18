package com.engineeringwithspringboot.showcase.scalingreads.app.support;

import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.TransactionTimedOutException;

/** What a database error means to a caller, read from its SQLSTATE however Spring wrapped it. */
public final class DatabaseErrors {

    private static final String LOCK_NOT_AVAILABLE = "55P03";   // lock_timeout
    private static final String QUERY_CANCELED = "57014";       // statement_timeout

    private DatabaseErrors() {
    }

    /** The database answered, but not in time: a lock or a statement took longer than its timeout. */
    public static boolean tooSlow(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof TransactionTimedOutException) {
                return true;
            }
        }
        var state = sqlState(error);
        return state.equals(LOCK_NOT_AVAILABLE) || state.equals(QUERY_CANCELED);
    }

    /** Waited in vain for a connection from the pool: it is full, or the database can't be reached. */
    public static boolean noConnection(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLTransientConnectionException) {
                return true;
            }
        }
        return false;
    }

    /** Not reached, shutting down, out of connections, or gone in the middle of it. */
    public static boolean unavailable(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof CannotCreateTransactionException || cause instanceof DataAccessResourceFailureException
                    || cause instanceof SQLTransientConnectionException) {
                return true;
            }
            if (cause instanceof TransactionSystemException failed && connectionLost(failed)) {
                return true;
            }
        }
        var state = sqlState(error);
        return state.startsWith("08") || state.startsWith("57P") || state.startsWith("53");
    }

    /**
     * The connection broke, so ending the transaction failed as well, and Spring reports that. What came first is in the
     * application exception, if it was a query. If it was the commit there is none, and the pool's own "Connection is
     * closed" has no SQLSTATE, which every error of the server's has.
     */
    private static boolean connectionLost(TransactionSystemException failed) {
        return failed.getApplicationException() != null ? unavailable(failed.getApplicationException())
                : failed.getCause() instanceof SQLException && sqlState(failed).isEmpty();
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
