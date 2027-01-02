package com.engineeringwithspringboot.showcase.instagram.post.stores;

import com.engineeringwithspringboot.showcase.instagram.post.support.Refused;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import software.amazon.awssdk.services.dynamodb.model.TransactionConflictException;

/** DynamoDB refuses a write to a row that a transaction is writing at that moment. That says nothing about the row: again, after a short pause. */
public final class Conflicts {

    private static final int TRIES = 5;

    private Conflicts() {
    }

    /** {@code write}: what it came to, or empty for "again". Five times, then 503 {@code busy}. */
    public static <T> T again(Supplier<Optional<T>> write) {
        for (int i = 1; i <= TRIES; i++) {
            try {
                var done = write.get();
                if (done.isPresent()) {
                    return done.get();
                }
            } catch (TransactionConflictException e) {
                // again
            }
            if (i < TRIES) {
                pause(ThreadLocalRandom.current().nextLong(5, 40L * i));
            }
        }
        throw new Refused(Refused.Code.BUSY);
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Refused(Refused.Code.BUSY);
        }
    }
}
