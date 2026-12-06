package com.engineeringwithspringboot.contention.support;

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
 */
@Component
public class TransactionRetrier {

    private final PlatformTransactionManager transactionManager;

    public TransactionRetrier(PlatformTransactionManager transactionManager) {
        this.transactionManager = transactionManager;
    }

    public <T> T execute(int isolationLevel, int maxAttempts, Supplier<T> work) {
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
                backOff(attempt);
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
