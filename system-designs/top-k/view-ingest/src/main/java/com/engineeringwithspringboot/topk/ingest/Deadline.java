package com.engineeringwithspringboot.topk.ingest;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * One deadline for a whole request: handing its views to the producer (which may block, up to {@code max.block.ms},
 * fetching metadata or waiting for buffer space) and waiting for their acknowledgements.
 */
final class Deadline {

    private final long at;

    Deadline(Duration budget) {
        this.at = System.nanoTime() + budget.toNanos();
    }

    void check() {
        if (System.nanoTime() >= at) {
            throw new ViewSender.NotRecorded("deadline passed while sending", null);
        }
    }

    void await(List<? extends CompletableFuture<?>> sends) {
        try {
            CompletableFuture.allOf(sends.toArray(CompletableFuture[]::new))
                    .get(Math.max(0, at - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (TimeoutException | ExecutionException e) {
            throw new ViewSender.NotRecorded("not acknowledged in time", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ViewSender.NotRecorded("interrupted", e);
        }
    }
}
