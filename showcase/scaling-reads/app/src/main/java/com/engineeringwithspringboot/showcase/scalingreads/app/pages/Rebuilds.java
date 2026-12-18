package com.engineeringwithspringboot.showcase.scalingreads.app.pages;

import com.engineeringwithspringboot.showcase.scalingreads.app.support.Busy;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;

/**
 * One rebuild of a product at a time in this instance; everybody else who needs the page waits for it. The rule that
 * makes this safe: <b>nobody joins a rebuild that has already begun to read.</b> Someone who sent a review and then
 * reloads would otherwise be given a page that was read before their review. They wait for the next rebuild instead,
 * which begins after the running one has ended, looks in Redis first and normally finds the new page there.
 *
 * <p>So there are at most two per product: one running, one that people can still join. The map holds only products
 * that are being rebuilt right now.
 */
final class Rebuilds<T> {

    static final Duration PATIENCE = Duration.ofSeconds(4);

    /** @param mine this caller did the work; false: somebody else did, and this caller waited */
    record Outcome<T>(T value, boolean mine) {
    }

    private record Line<T>(CompletableFuture<T> running, CompletableFuture<T> open) {

        Line<T> orNothing() {
            return running == null && open == null ? null : this;
        }
    }

    private final ConcurrentHashMap<Long, Line<T>> lines = new ConcurrentHashMap<>();

    /**
     * @param work does the rebuild. It is given the door, which it must close before it looks at anything, in Redis or
     *             in Postgres: until then others join, and what it finds is their answer too.
     */
    Outcome<T> joinOrStart(long product, Function<Runnable, T> work) {
        var mine = new CompletableFuture<T>();
        var line = lines.compute(product, (id, now) -> now == null ? new Line<>(null, mine)
                : now.open() == null ? new Line<>(now.running(), mine) : now);
        if (line.open() != mine) {
            return new Outcome<>(waitFor(line.open()), false);
        }
        T value;
        try {
            if (line.running() != null) {
                waitUntilOver(line.running());
            }
            value = work.apply(() -> lines.computeIfPresent(product, (id, now) ->
                    now.open() == mine ? new Line<>(mine, null) : now));
        } catch (Throwable e) {
            leave(product, mine);
            mine.completeExceptionally(e);
            throw e;
        }
        leave(product, mine);
        mine.complete(value);
        return new Outcome<>(value, true);
    }

    private void leave(long product, CompletableFuture<T> mine) {
        lines.computeIfPresent(product, (id, now) -> new Line<>(now.running() == mine ? null : now.running(),
                now.open() == mine ? null : now.open()).orNothing());
    }

    int running() {
        return lines.size();
    }

    private static <T> T waitFor(CompletableFuture<T> rebuild) {
        try {
            return rebuild.get(PATIENCE.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException failure) {
                throw failure;
            }
            throw new IllegalStateException("the rebuild failed", e.getCause());
        } catch (TimeoutException e) {
            throw new Busy("waited " + PATIENCE.toSeconds() + " s for another reader's rebuild");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting for a rebuild", e);
        }
    }

    /** How it ended doesn't matter here: the next one finds out for itself. */
    private static void waitUntilOver(CompletableFuture<?> rebuild) {
        try {
            rebuild.handle((value, failure) -> null).get(PATIENCE.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            throw new IllegalStateException(e);
        } catch (TimeoutException e) {
            throw new Busy("waited " + PATIENCE.toSeconds() + " s for another reader's rebuild");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting for a rebuild", e);
        }
    }
}
