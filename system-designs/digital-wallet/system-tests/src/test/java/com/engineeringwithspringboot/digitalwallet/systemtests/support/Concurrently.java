package com.engineeringwithspringboot.digitalwallet.systemtests.support;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntFunction;

/** Runs {@code n} requests at once: each on its own virtual thread, all released together by a latch. */
public final class Concurrently {

    private Concurrently() {
    }

    public static <T> List<T> run(int n, IntFunction<T> request) {
        return await(start(n, request));
    }

    /** Starts them and returns at once (the caller inspects the system while they run). */
    public static <T> List<Future<T>> start(int n, IntFunction<T> request) {
        var go = new CountDownLatch(1);
        var executor = Executors.newVirtualThreadPerTaskExecutor();
        var futures = new ArrayList<Future<T>>();
        for (int i = 0; i < n; i++) {
            int index = i;
            futures.add(executor.submit(() -> {
                go.await();
                return request.apply(index);
            }));
        }
        go.countDown();
        executor.shutdown();
        return futures;
    }

    public static <T> List<T> await(List<Future<T>> futures) {
        var results = new ArrayList<T>();
        for (var future : futures) {
            try {
                results.add(future.get());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            } catch (ExecutionException e) {
                throw new IllegalStateException(e.getCause());
            }
        }
        return results;
    }
}
