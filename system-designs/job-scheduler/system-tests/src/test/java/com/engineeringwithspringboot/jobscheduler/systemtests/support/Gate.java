package com.engineeringwithspringboot.jobscheduler.systemtests.support;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Holds whoever arrives until the test opens it. */
public final class Gate {

    private final CountDownLatch arrived = new CountDownLatch(1);
    private final CountDownLatch open = new CountDownLatch(1);

    /** Called by the code under test. */
    public void pass() {
        arrived.countDown();
        await(open, "the test never opened the gate");
    }

    /** Called by the test: somebody is being held now. */
    public void awaitArrival() {
        await(arrived, "nobody came to the gate");
    }

    public void open() {
        open.countDown();
    }

    private static void await(CountDownLatch latch, String otherwise) {
        try {
            if (!latch.await(20, TimeUnit.SECONDS)) {
                throw new AssertionError(otherwise);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
