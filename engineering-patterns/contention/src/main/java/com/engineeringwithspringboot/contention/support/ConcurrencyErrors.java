package com.engineeringwithspringboot.contention.support;

import java.sql.SQLException;
import org.springframework.dao.ConcurrencyFailureException;

/** Recognises "you lost a race, try again" errors however they were wrapped. */
public final class ConcurrencyErrors {

    /** PostgreSQL: could not serialize access (SERIALIZABLE / concurrent update). */
    public static final String SERIALIZATION_FAILURE = "40001";
    /** PostgreSQL: deadlock detected. */
    public static final String DEADLOCK_DETECTED = "40P01";

    private ConcurrencyErrors() {
    }

    public static boolean isRetryable(Throwable error) {
        for (Throwable cause = error; cause != null; cause = next(cause)) {
            if (cause instanceof VersionConflictException || cause instanceof ConcurrencyFailureException) {
                return true;
            }
            if (cause instanceof SQLException sql
                    && (SERIALIZATION_FAILURE.equals(sql.getSQLState()) || DEADLOCK_DETECTED.equals(sql.getSQLState()))) {
                return true;
            }
        }
        return false;
    }

    /** Why a retryable error happened, for counting: {@code serialization-failure}, {@code deadlock} or {@code version-conflict}. */
    public static String reason(Throwable error) {
        for (Throwable cause = error; cause != null; cause = next(cause)) {
            if (cause instanceof SQLException sql && SERIALIZATION_FAILURE.equals(sql.getSQLState())) {
                return "serialization-failure";
            }
            if (cause instanceof SQLException sql && DEADLOCK_DETECTED.equals(sql.getSQLState())) {
                return "deadlock";
            }
            if (cause instanceof VersionConflictException) {
                return "version-conflict";
            }
        }
        return "other";
    }

    public static boolean isDeadlock(Throwable error) {
        for (Throwable cause = error; cause != null; cause = next(cause)) {
            if (cause instanceof SQLException sql && DEADLOCK_DETECTED.equals(sql.getSQLState())) {
                return true;
            }
        }
        return false;
    }

    private static Throwable next(Throwable t) {
        return t.getCause() == t ? null : t.getCause();
    }
}
