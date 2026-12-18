package com.engineeringwithspringboot.showcase.digitalwallet.outside.support;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.IntFunction;

/** Runs {@code n} requests at once, each on a thread of its own, released together. */
public final class Together {

    private Together() {
    }

    public static <T> List<T> run(int n, IntFunction<T> request) {
        return results(start(n, request));
    }

    /** Starts them and returns, so that a test can look while they run. */
    public static <T> List<Future<T>> start(int n, IntFunction<T> request) {
        var go = new CountDownLatch(1);
        var futures = new ArrayList<Future<T>>();
        var threads = Executors.newVirtualThreadPerTaskExecutor();
        for (int i = 0; i < n; i++) {
            int index = i;
            futures.add(threads.submit(() -> {
                go.await();
                return request.apply(index);
            }));
        }
        go.countDown();
        threads.shutdown();
        return futures;
    }

    public static <T> List<T> results(List<Future<T>> futures) {
        var results = new ArrayList<T>();
        for (var future : futures) {
            try {
                results.add(future.get(60, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            } catch (TimeoutException e) {
                throw new AssertionError("a request hasn't ended after a minute", e);
            } catch (ExecutionException e) {
                throw new AssertionError("a request failed", e.getCause());
            }
        }
        return results;
    }
}
