package com.engineeringwithspringboot.showcase.strava.activity.support;

import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.Set;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;

/** What a database error means to a caller, read from its SQLSTATE however Spring wrapped it. */
public final class DatabaseErrors {

    /** Our own connections were all taken for too long: the database is there. */
    public static final class Crowded extends SQLTransientConnectionException {
        public Crowded() {
            super("no free connection in time");
        }
    }

    /** lock_timeout, statement_timeout, transaction_timeout, and the deadlock's loser. */
    private static final Set<String> TOO_SLOW = Set.of("55P03", "57014", "25P04", "40P01");

    private DatabaseErrors() {
    }

    /** The database is there, but it didn't get to it in time. */
    public static boolean tooSlow(Throwable error) {
        return has(first(error), Crowded.class) || TOO_SLOW.contains(sqlState(first(error)));
    }

    /** Not reached, shutting down, or gone in the middle of it. */
    public static boolean unavailable(Throwable error) {
        var first = first(error);
        if (tooSlow(first)) {
            return false;
        }
        var state = sqlState(first);
        return has(first, CannotCreateTransactionException.class) || has(first, DataAccessResourceFailureException.class)
                || has(first, SQLTransientConnectionException.class)
                // The commit failed, and the pool's own "Connection is closed" has no SQLSTATE, which every error of the server's has.
                || first instanceof TransactionSystemException && state.isEmpty()
                || state.startsWith("08") || state.startsWith("57P") || state.startsWith("53");
    }

    public static String sqlState(Throwable error) {
        for (var cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && sql.getSQLState() != null) {
                return sql.getSQLState();
            }
        }
        return "";
    }

    /** A broken connection can't be rolled back either, and Spring reports that: what came first is the reason. */
    private static Throwable first(Throwable error) {
        return error instanceof TransactionSystemException failed && failed.getApplicationException() != null
                ? failed.getApplicationException() : error;
    }

    private static boolean has(Throwable error, Class<? extends Throwable> type) {
        for (var cause = error; cause != null; cause = cause.getCause()) {
            if (type.isInstance(cause)) {
                return true;
            }
        }
        return false;
    }
}
