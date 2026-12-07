package com.engineeringwithspringboot.longrunningtasks;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntFunction;

/**
 * Runs {@code n} tasks that all start at the same instant: every task waits on one
 * latch, then the latch opens. Exceptions are captured per task, not thrown.
 */
public final class Race {

    public sealed interface Outcome<T> {
        record Ok<T>(T value) implements Outcome<T> {
        }

        record Failed<T>(Throwable error) implements Outcome<T> {
        }
    }

    private Race() {
    }

    public static <T> List<Outcome<T>> run(int n, IntFunction<T> task) throws InterruptedException {
        var startingGun = new CountDownLatch(1);
        var futures = new ArrayList<Future<T>>(n);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < n; i++) {
                int index = i;
                futures.add(executor.submit(() -> {
                    startingGun.await();
                    return task.apply(index);
                }));
            }
            startingGun.countDown();
        } // close() waits for every task

        var outcomes = new ArrayList<Outcome<T>>(n);
        for (var future : futures) {
            try {
                outcomes.add(new Outcome.Ok<>(future.get()));
            } catch (ExecutionException e) {
                outcomes.add(new Outcome.Failed<>(e.getCause()));
            }
        }
        return outcomes;
    }

    public static <T> List<T> values(List<Outcome<T>> outcomes) {
        return outcomes.stream()
                .filter(o -> o instanceof Outcome.Ok<T>)
                .map(o -> ((Outcome.Ok<T>) o).value())
                .toList();
    }

    public static long failures(List<? extends Outcome<?>> outcomes) {
        return outcomes.stream().filter(o -> o instanceof Outcome.Failed<?>).count();
    }
}
