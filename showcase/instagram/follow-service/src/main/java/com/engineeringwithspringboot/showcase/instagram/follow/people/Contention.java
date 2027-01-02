package com.engineeringwithspringboot.showcase.instagram.follow.people;

import com.engineeringwithspringboot.showcase.instagram.follow.support.Refused;
import com.engineeringwithspringboot.showcase.instagram.follow.support.Refused.Code;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;

/** Two writers of the same row: DynamoDB lets one through and turns the other away. That one tries again after a random pause. */
final class Contention {

    private static final int TRIES = 8;

    private Contention() {
    }

    /** @param write false: somebody else was at it. After eight of those it is 503 {@code busy} */
    static void tryUntilDone(BooleanSupplier write) {
        for (int attempt = 1; !write.getAsBoolean(); attempt++) {
            if (attempt == TRIES) {
                throw new Refused(Code.BUSY);
            }
            pause(attempt);
        }
    }

    private static void pause(int attempt) {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextLong(1, 10L << attempt));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", e);
        }
    }
}
