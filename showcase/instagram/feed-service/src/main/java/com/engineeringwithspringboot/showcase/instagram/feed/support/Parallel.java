package com.engineeringwithspringboot.showcase.instagram.feed.support;

import io.micrometer.context.ContextSnapshotFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

/**
 * The same request for many keys, a few at a time, on virtual threads that keep the caller's trace. A thread for each of the few, not for
 * each key.
 */
public final class Parallel {

    private static final ContextSnapshotFactory CONTEXT = ContextSnapshotFactory.builder().build();

    private Parallel() {
    }

    /** The results in the order of {@code inputs}. After a failure nothing more is started, and it is thrown. */
    public static <T, R> List<R> map(List<T> inputs, int atOnce, Function<T, R> work) {
        if (inputs.size() <= 1) {
            return inputs.stream().map(work).toList();
        }
        var results = new ArrayList<R>(inputs.stream().map(input -> (R) null).toList());
        var next = new AtomicInteger();
        var failure = new AtomicReference<Throwable>();
        Runnable takeTurns = () -> {
            for (int i; failure.get() == null && (i = next.getAndIncrement()) < inputs.size(); ) {
                try {
                    results.set(i, work.apply(inputs.get(i)));
                } catch (RuntimeException | Error e) {
                    failure.compareAndSet(null, e);
                }
            }
        };
        var context = CONTEXT.captureAll();
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < Math.min(atOnce, inputs.size()); i++) {
                threads.submit(context.wrap(takeTurns));
            }
        }                                                    // waits for all of them
        switch (failure.get()) {
            case null -> {
                return results;
            }
            case Error e -> throw e;
            case Throwable e -> throw (RuntimeException) e;
        }
    }
}
