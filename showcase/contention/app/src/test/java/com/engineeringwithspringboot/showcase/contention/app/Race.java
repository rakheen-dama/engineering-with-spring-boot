package com.engineeringwithspringboot.showcase.contention.app;

import com.engineeringwithspringboot.showcase.contention.app.support.Refused;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntFunction;

/**
 * Runs n tasks on virtual threads, all let go by one latch.
 *
 * @param won      what the tasks that went through returned
 * @param refused  the rules said no
 * @param failed   anything else: never expected
 */
public record Race<T>(List<T> won, List<Refused> refused, List<Throwable> failed) {

    public static <T> Race<T> run(int n, IntFunction<T> task) {
        var start = new CountDownLatch(1);
        var futures = new ArrayList<Future<T>>(n);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < n; i++) {
                int index = i;
                futures.add(executor.submit(() -> {
                    start.await();
                    return task.apply(index);
                }));
            }
            start.countDown();
        }   // close() waits for every task
        var race = new Race<T>(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        for (var future : futures) {
            try {
                race.won.add(future.get());
            } catch (ExecutionException e) {
                if (e.getCause() instanceof Refused refused) {
                    race.refused.add(refused);
                } else {
                    race.failed.add(e.getCause());
                }
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
        return race;
    }

    public long refused(Refused.Code code) {
        return refused.stream().filter(r -> r.code() == code).count();
    }
}
