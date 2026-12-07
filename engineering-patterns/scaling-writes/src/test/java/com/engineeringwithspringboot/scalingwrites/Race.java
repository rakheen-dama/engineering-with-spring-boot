package com.engineeringwithspringboot.scalingwrites;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntFunction;

public final class Race {

    public sealed interface Outcome<T> permits Success, Failure {}
    public record Success<T>(T value) implements Outcome<T> {}
    public record Failure<T>(Exception exception) implements Outcome<T> {}

    public static <T> List<Outcome<T>> run(int threads, IntFunction<T> task) throws Exception {
        var ready = new CountDownLatch(threads);
        var go = new CountDownLatch(1);

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Outcome<T>>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                int idx = i;
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    go.await();
                    try {
                        return (Outcome<T>) new Success<>(task.apply(idx));
                    } catch (Exception e) {
                        return (Outcome<T>) new Failure<>(e);
                    }
                }));
            }
            ready.await();
            go.countDown();

            List<Outcome<T>> results = new ArrayList<>();
            for (var f : futures) results.add(f.get());
            return results;
        }
    }

    public static <T> List<T> values(List<Outcome<T>> outcomes) {
        return outcomes.stream()
                .filter(o -> o instanceof Success<T>)
                .map(o -> ((Success<T>) o).value())
                .toList();
    }

    public static long failures(List<?> outcomes) {
        return outcomes.stream().filter(o -> o instanceof Failure<?>).count();
    }

    private Race() {}
}
