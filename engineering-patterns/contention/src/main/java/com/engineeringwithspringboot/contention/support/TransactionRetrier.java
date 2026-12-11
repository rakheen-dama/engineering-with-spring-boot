package com.engineeringwithspringboot.contention.support;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs work in a fresh transaction and retries it when it loses a race
 * (version conflict, serialization failure, deadlock).
 *
 * <p>The retry loop is written out on purpose: the retry must wrap the whole
 * transaction, never sit inside it, and an explicit loop makes that obvious on
 * screen. Spring Framework 7's {@code @Retryable} can do the same job if the
 * annotated method is on a different bean from the {@code @Transactional} one.
 *
 * <p>Every retry is counted as {@code contention.retries}, tagged with the strategy and the reason
 * ({@code version-conflict}, {@code serialization-failure}, {@code deadlock}). Retries per booking is
 * the hardware-independent cost of the optimistic and SERIALIZABLE strategies.
 */
@Component
public class TransactionRetrier {

    public static final String RETRIES = "contention.retries";

    private final PlatformTransactionManager transactionManager;
    private final MeterRegistry meters;

    public TransactionRetrier(PlatformTransactionManager transactionManager, MeterRegistry meters) {
        this.transactionManager = transactionManager;
        this.meters = meters;
    }

    public <T> T execute(String strategy, int isolationLevel, int maxAttempts, Supplier<T> work) {
        var template = new TransactionTemplate(transactionManager);
        template.setIsolationLevel(isolationLevel);

        RuntimeException lastFailure = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                return template.execute(status -> work.get());
            } catch (RuntimeException e) {
                if (!ConcurrencyErrors.isRetryable(e)) {
                    throw e;
                }
                lastFailure = e;
                if (attempt < maxAttempts) {   // only count (and wait for) a retry that will actually happen
                    meters.counter(RETRIES, "strategy", strategy, "reason", ConcurrencyErrors.reason(e)).increment();
                    backOff(attempt);
                }
            }
        }
        throw new RetriesExhaustedException(maxAttempts, lastFailure);
    }

    /** Small randomised pause so the losers don't all retry in lock-step. */
    private static void backOff(int attempt) {
        long ceilingMillis = Math.min(50, 1L << Math.min(attempt, 6));
        try {
            Thread.sleep(ThreadLocalRandom.current().nextLong(ceilingMillis + 1));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while backing off", e);
        }
    }
}
