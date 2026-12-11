package com.engineeringwithspringboot.dynamodb;

import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Releases every worker at once from a latch, on virtual threads; rethrows the first failure. */
public final class Race {

    @FunctionalInterface
    public interface Task {
        void run(int worker) throws Exception;
    }

    public static void run(int workers, Task task) throws Exception {
        var ready = new CountDownLatch(workers);
        var go = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var futures = new ArrayList<Future<Void>>();
            for (int i = 0; i < workers; i++) {
                int worker = i;
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    go.await();
                    task.run(worker);
                    return null;
                }));
            }
            try {
                ready.await();
            } catch (InterruptedException e) {
                executor.shutdownNow();   // the workers wait on `go`; closing the executor would wait for them forever
                throw e;
            }
            go.countDown();
            for (var f : futures) f.get();
        }
    }

    private Race() {
    }
}
