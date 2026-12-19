package com.engineeringwithspringboot.strava.phone.live;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * A few threads for every phone in this process, with a short queue. When it is full the oldest update is dropped:
 * a newer one says more, and recording never waits.
 */
public class BackgroundChannel implements LiveChannel, AutoCloseable {

    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(4, 4, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(64), Thread.ofPlatform().name("live-", 0).daemon().factory(),
            new ThreadPoolExecutor.DiscardOldestPolicy());

    @Override
    public void run(Runnable send) {
        executor.execute(send);
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}
