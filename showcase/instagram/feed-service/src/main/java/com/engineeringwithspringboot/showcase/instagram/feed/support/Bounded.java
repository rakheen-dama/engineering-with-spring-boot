package com.engineeringwithspringboot.showcase.instagram.feed.support;

import io.micrometer.context.ContextSnapshotFactory;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * Work with an end, whatever it hangs on: a name that isn't found, a connection, an answer that trickles. The time limits of the clients are
 * each for one of these. It runs on a thread of its own, in the caller's trace.
 */
public final class Bounded {

    /** It took longer, and was interrupted. */
    public static final class TooLong extends RuntimeException {

        private TooLong(Duration limit) {
            super("took longer than " + limit.toMillis() + " ms", null, false, false);
        }
    }

    private static final ContextSnapshotFactory CONTEXT = ContextSnapshotFactory.builder().build();

    private Bounded() {
    }

    public static <T> T within(Duration limit, Supplier<T> work) {
        return within(limit, Duration.ZERO, work);
    }

    /** @param ending how long to wait for the end of work that took too long, so that it isn't still at it when somebody begins anew */
    public static <T> T within(Duration limit, Duration ending, Supplier<T> work) {
        var result = new CompletableFuture<T>();
        var thread = Thread.ofVirtual().start(CONTEXT.captureAll().wrap(() -> {
            try {
                result.complete(work.get());
            } catch (Throwable e) {
                result.completeExceptionally(e);
            }
        }));
        try {
            return result.get(limit.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            thread.interrupt();
            await(thread, ending);
            throw new TooLong(limit);
        } catch (InterruptedException e) {
            thread.interrupt();
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", e);
        } catch (ExecutionException e) {
            switch (e.getCause()) {
                case RuntimeException failure -> throw failure;
                case Error failure -> throw failure;
                default -> throw new IllegalStateException(e.getCause());
            }
        }
    }

    private static void await(Thread thread, Duration ending) {
        try {
            if (ending.isPositive()) {
                thread.join(ending);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
