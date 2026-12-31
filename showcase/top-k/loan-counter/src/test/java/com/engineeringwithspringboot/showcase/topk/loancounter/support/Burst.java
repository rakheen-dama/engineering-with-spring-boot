package com.engineeringwithspringboot.showcase.topk.loancounter.support;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Desks that hand in without a pause, from several threads. Some requests come twice, some attempts are aborted and made again,
 * and some transactions stay open for a while, with others committed behind them. Half of the loans are of a few popular titles,
 * half of a title that is lent once: whether a request is counted, and wholly, can be told from outside.
 */
public final class Burst implements AutoCloseable {

    private static final int THREADS = 6;

    public final Desks desks;
    private final ExecutorService threads = Executors.newFixedThreadPool(THREADS);
    private final CountDownLatch stop = new CountDownLatch(1);
    private final List<Future<?>> running = new ArrayList<>();
    private final AtomicInteger number = new AtomicInteger();

    /** @param pause between two requests of a thread, in ms */
    public Burst(Counter counter, int pause) {
        desks = new Desks(counter.kafka, counter.topic);
        for (int thread = 0; thread < THREADS; thread++) {
            int seed = thread;
            running.add(threads.submit(() -> handIn(new Random(seed), pause, seed == 0)));
        }
    }

    /** @param slow holds a transaction open now and then, for longer than it takes from a mark's question to its answer */
    private void handIn(Random random, int pause, boolean slow) {
        while (!pause(pause)) {
            int mine = number.incrementAndGet();
            var request = desks.request("once-" + mine + "-a", "popular-" + random.nextInt(8), "once-" + mine + "-b", "popular-" + random.nextInt(8));
            var producer = desks.producer();
            int luck = random.nextInt(100);
            if (luck < 10) {                                          // the answer never came; the desk tries again
                producer.beginTransaction();
                desks.send(producer, request);
                producer.flush();
                producer.abortTransaction();
            }
            producer.beginTransaction();
            desks.send(producer, request);
            if (slow && luck >= 98) {
                producer.flush();
                pause(2_600);
            }
            producer.commitTransaction();
            desks.accept(request);
            if (luck >= 10 && luck < 25) {
                desks.handIn(request);
            }
        }
    }

    private boolean pause(int millis) {
        try {
            return stop.await(millis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return true;
        }
    }

    /** Stops handing in; what a thread couldn't do is thrown here. */
    public Desks end() {
        stop.countDown();
        for (var one : running) {
            try {
                one.get(60, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new IllegalStateException("a desk couldn't hand in", e);
            }
        }
        return desks;
    }

    @Override
    public void close() {
        stop.countDown();
        threads.shutdownNow();
        desks.close();
    }
}
