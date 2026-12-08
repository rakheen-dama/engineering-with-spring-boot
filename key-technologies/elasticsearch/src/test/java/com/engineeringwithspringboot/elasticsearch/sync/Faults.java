package com.engineeringwithspringboot.elasticsearch.sync;

import org.springframework.boot.test.context.TestComponent;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Test-only {@link IndexingHook}: crash or pause the write of one book version on its way to Elasticsearch. */
@TestComponent
public class Faults implements IndexingHook {

    public static class SimulatedCrash extends RuntimeException {
        SimulatedCrash(long bookId, long version) {
            super("simulated crash before indexing book " + bookId + " v" + version);
        }
    }

    public record Pause(long bookId, long version, CountDownLatch arrived, CountDownLatch go) {
        public void awaitReached() throws InterruptedException {
            if (!arrived.await(10, TimeUnit.SECONDS)) throw new AssertionError("write never reached the pause");
        }

        public void release() {
            go.countDown();
        }
    }

    private volatile long crashBook = -1, crashVersion = -1;
    private volatile Pause pause;

    public void reset() {
        crashBook = crashVersion = -1;
        if (pause != null) pause.release();
        pause = null;
    }

    /** The next attempt to index this version dies, once. */
    public void crashBefore(long bookId, long version) {
        crashBook = bookId;
        crashVersion = version;
    }

    /** The write of this version waits until released. */
    public Pause pauseBefore(long bookId, long version) {
        pause = new Pause(bookId, version, new CountDownLatch(1), new CountDownLatch(1));
        return pause;
    }

    @Override
    public void beforeIndex(long bookId, long version) {
        if (bookId == crashBook && version == crashVersion) {
            crashBook = crashVersion = -1;
            throw new SimulatedCrash(bookId, version);
        }
        var p = pause;
        if (p != null && p.bookId() == bookId && p.version() == version) {
            p.arrived().countDown();
            try {
                p.go().await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
