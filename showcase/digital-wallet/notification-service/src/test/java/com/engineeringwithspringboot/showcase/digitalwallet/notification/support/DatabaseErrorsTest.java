package com.engineeringwithspringboot.showcase.digitalwallet.notification.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.TransactionSystemException;

class DatabaseErrorsTest {

    /** The connection broke in the middle: the query fails, then the rollback too, and Spring reports the rollback. */
    @Test
    void aRollbackThatFailedBecauseTheDatabaseWentIsUnavailable() {
        assertThat(DatabaseErrors.unavailable(rollbackFailedAfter(
                new DataAccessResourceFailureException("I/O error", new SQLException("gone", "08006"))))).isTrue();
    }

    /** The commit failed, then the rollback too; Spring doesn't say what the first error was. */
    @Test
    void aRollbackThatFailedAfterAFailedCommitIsUnavailable() {
        assertThat(DatabaseErrors.unavailable(
                new TransactionSystemException("JDBC rollback failed", new SQLException("Connection is closed")))).isTrue();
    }

    @Test
    void aRollbackThatFailedAfterAnotherErrorIsABug() {
        assertThat(DatabaseErrors.unavailable(rollbackFailedAfter(new DataIntegrityViolationException("ours")))).isFalse();
    }

    private static TransactionSystemException rollbackFailedAfter(Throwable error) {
        var failure = new TransactionSystemException("JDBC rollback failed", new SQLException("Connection is closed"));
        failure.initApplicationException(error);
        return failure;
    }
}
