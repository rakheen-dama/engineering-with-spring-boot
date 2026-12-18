package com.engineeringwithspringboot.showcase.contention.app.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.TransactionDefinition;

/** The retry loop by itself, without a database. */
class TransactionsTest {

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final Transactions transactions = new Transactions(new NoDatabase(), meters);

    @Test
    void runsAgainAfterADeadlockAndCountsIt() {
        var calls = new AtomicInteger();

        var done = transactions.run(() -> {
            if (calls.incrementAndGet() == 1) {
                throw lost("40P01");
            }
            return "held";
        });

        assertThat(done).isEqualTo(new Transactions.Done<>("held", 1));
        assertThat(retries("deadlock")).isEqualTo(1);
        assertThat(retries("serialization-failure")).isZero();
    }

    @Test
    void givesUpAfterThreeAttempts() {
        var calls = new AtomicInteger();

        assertThatThrownBy(() -> transactions.run(() -> {
            calls.incrementAndGet();
            throw lost("40001");
        })).isInstanceOf(CannotAcquireLockException.class);

        assertThat(calls).hasValue(3);
        assertThat(retries("serialization-failure")).as("attempts 2 and 3").isEqualTo(2);
    }

    @Test
    void neverRepeatsARefusalOrALockTimeout() {
        for (RuntimeException e : new RuntimeException[] {new Refused(Refused.Code.SEAT_TAKEN, "taken"), lost("55P03")}) {
            var calls = new AtomicInteger();
            assertThatThrownBy(() -> transactions.run(() -> {
                calls.incrementAndGet();
                throw e;
            })).isSameAs(e);
            assertThat(calls).hasValue(1);
        }
    }

    private static CannotAcquireLockException lost(String sqlState) {
        return new CannotAcquireLockException("lost", new SQLException("lost", sqlState));
    }

    private double retries(String reason) {
        return meters.get(Transactions.RETRIES).tag("reason", reason).counter().count();
    }

    private static final class NoDatabase extends AbstractPlatformTransactionManager {

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
        }
    }
}
