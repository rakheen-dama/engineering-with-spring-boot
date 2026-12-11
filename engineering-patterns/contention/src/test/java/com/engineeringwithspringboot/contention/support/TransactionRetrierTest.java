package com.engineeringwithspringboot.contention.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

/**
 * Retries are the cost of the optimistic and SERIALIZABLE strategies, so each one is counted
 * ({@code contention.retries}, tagged by strategy and reason) for the k6 sweep to report.
 */
class TransactionRetrierTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final TransactionRetrier retrier = new TransactionRetrier(new NoOpTransactionManager(), registry);

    @Test
    void countsEachRetryByStrategyAndReason() {
        var calls = new AtomicInteger();

        String result = retrier.execute("optimistic", TransactionDefinition.ISOLATION_READ_COMMITTED, 10, () -> {
            if (calls.incrementAndGet() <= 2) {
                throw new VersionConflictException("someone got there first");
            }
            return "booked";
        });

        assertThat(result).isEqualTo("booked");
        assertThat(retries("optimistic", "version-conflict")).isEqualTo(2);
    }

    @Test
    void namesSerializationFailuresAndDeadlocksBySqlState() {
        var calls = new AtomicInteger();

        retrier.execute("limit-serializable", TransactionDefinition.ISOLATION_SERIALIZABLE, 10, () -> switch (calls.incrementAndGet()) {
            case 1 -> throw new CannotAcquireLockException("abort", new SQLException("could not serialize access", "40001"));
            case 2 -> throw new CannotAcquireLockException("abort", new SQLException("deadlock detected", "40P01"));
            default -> "booked";
        });

        assertThat(retries("limit-serializable", "serialization-failure")).isEqualTo(1);
        assertThat(retries("limit-serializable", "deadlock")).isEqualTo(1);
    }

    @Test
    void theLastFailedAttemptIsNotARetry() {
        assertThatThrownBy(() -> retrier.execute("optimistic", TransactionDefinition.ISOLATION_READ_COMMITTED, 3, () -> {
            throw new VersionConflictException("always loses");
        })).isInstanceOf(RetriesExhaustedException.class);

        assertThat(retries("optimistic", "version-conflict")).isEqualTo(2);   // attempts 2 and 3
    }

    @Test
    void doesNotCountErrorsItDoesNotRetry() {
        assertThatThrownBy(() -> retrier.execute("optimistic", TransactionDefinition.ISOLATION_READ_COMMITTED, 10, () -> {
            throw new IllegalStateException("not a race");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(registry.find(TransactionRetrier.RETRIES).counters()).isEmpty();
    }

    private double retries(String strategy, String reason) {
        var counter = registry.find(TransactionRetrier.RETRIES).tag("strategy", strategy).tag("reason", reason).counter();
        return counter == null ? 0 : counter.count();
    }

    /** Runs the work with no real transaction: this test is about the retry loop, not the database. */
    private static final class NoOpTransactionManager implements PlatformTransactionManager {
        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
        }

        @Override
        public void rollback(TransactionStatus status) {
        }
    }
}
