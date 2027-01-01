package com.engineeringwithspringboot.showcase.topk.desks.books;

import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;

/** What a database error means, read from its SQLSTATE however Spring wrapped it. */
public final class DatabaseErrors {

    private DatabaseErrors() {
    }

    /** Not reached, shutting down, gone in the middle of it, or still without its tables: later it will be there. */
    public static boolean away(Throwable error) {
        for (var cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof CannotCreateTransactionException || cause instanceof DataAccessResourceFailureException
                    || cause instanceof SQLTransientConnectionException) {
                return true;
            }
        }
        var state = sqlState(error);
        // The commit failed, and the pool's own "Connection is closed" has no SQLSTATE, which every error of the server's has.
        return error instanceof TransactionSystemException && state.isEmpty()
                || state.startsWith("08") || state.startsWith("57P") || state.startsWith("53") || state.equals("55000") || withoutTables(error);
    }

    /** A new database, before the first round. */
    static boolean withoutTables(Throwable error) {
        return sqlState(error).equals("42P01");
    }

    private static String sqlState(Throwable error) {
        for (var cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && sql.getSQLState() != null) {
                return sql.getSQLState();
            }
        }
        return "";
    }
}
