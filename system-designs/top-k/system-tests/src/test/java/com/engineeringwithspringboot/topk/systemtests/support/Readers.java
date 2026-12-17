package com.engineeringwithspringboot.topk.systemtests.support;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Many readers at once: all released together by a latch, each on its own virtual thread. */
public final class Readers {

    private Readers() {
    }

    /** {@code n} reads of a window's top K; returns their statuses. */
    public static List<Integer> readTogether(Api api, int n, String window, int k) throws Exception {
        var start = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var futures = new ArrayList<Future<Integer>>();
            for (int i = 0; i < n; i++) {
                futures.add(executor.submit(() -> {
                    start.await();
                    return api.topK(window, k).status();
                }));
            }
            start.countDown();
            var statuses = new ArrayList<Integer>();
            for (var f : futures) {
                statuses.add(f.get());
            }
            return statuses;
        }
    }
}
