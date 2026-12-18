package com.engineeringwithspringboot.showcase.digitalwallet.outside.support;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;

/** Runs {@code n} requests at once, each on a thread of its own, released together. */
public final class Together {

    private Together() {
    }

    public static <T> List<T> run(int n, IntFunction<T> request) throws Exception {
        var go = new CountDownLatch(1);
        var futures = new ArrayList<Future<T>>();
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < n; i++) {
                int index = i;
                futures.add(threads.submit(() -> {
                    go.await(10, TimeUnit.SECONDS);
                    return request.apply(index);
                }));
            }
            go.countDown();
            var results = new ArrayList<T>();
            for (var future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            go.countDown();
        }
    }
}
