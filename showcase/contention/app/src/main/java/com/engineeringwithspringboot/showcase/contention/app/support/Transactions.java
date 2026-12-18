package com.engineeringwithspringboot.showcase.contention.app.support;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs work in a transaction, and again in a fresh one if it lost to a deadlock or a serialization failure: at most
 * {@value #ATTEMPTS} attempts. None of the app's paths should ever need it ({@link LockOrder}), so every retry is
 * counted ({@code frontrow.retries{reason}}) and logged: one that isn't zero is something to look at.
 */
@Component
public class Transactions {

    public static final String RETRIES = "frontrow.retries";
    static final int ATTEMPTS = 3;

    private static final Logger log = LoggerFactory.getLogger(Transactions.class);

    /** What the work returned, and how many times it had to be started again. */
    public record Done<T>(T value, int retries) {
    }

    private final TransactionTemplate transaction;
    private final Map<String, Counter> retries;

    public Transactions(PlatformTransactionManager transactionManager, MeterRegistry meters) {
        this.transaction = new TransactionTemplate(transactionManager);
        // Registered up front, so that "no retries" reads as 0 and not as a missing series.
        this.retries = Map.of(
                "deadlock", meters.counter(RETRIES, "reason", "deadlock"),
                "serialization-failure", meters.counter(RETRIES, "reason", "serialization-failure"));
    }

    public <T> Done<T> run(Supplier<T> work) {
        for (int attempt = 1; ; attempt++) {
            try {
                return new Done<>(transaction.execute(status -> work.get()), attempt - 1);
            } catch (RuntimeException e) {
                var reason = DatabaseErrors.retryReason(e);
                if (reason.isEmpty() || attempt == ATTEMPTS) {
                    throw e;
                }
                retries.get(reason.get()).increment();
                log.warn("transaction lost to a {}; attempt {} of {} follows", reason.get(), attempt + 1, ATTEMPTS);
                pause();
            }
        }
    }

    /** A few random milliseconds, so that two losers don't meet again in step. */
    private static void pause() {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextLong(5, 30));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted between attempts", e);
        }
    }
}
