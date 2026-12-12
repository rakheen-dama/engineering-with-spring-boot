package com.engineeringwithspringboot.scalingreads.stampede;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Test-only gate: once armed with {@link #hold(int)}, the first {@code parties} readers that miss the cache wait there
 * until the test opens the gate; later readers pass straight through. The test learns that they have all missed from
 * {@link Hold#awaitArrivals()}. A gate still shut after 10 s fails the read instead of letting it through: a read that
 * went ahead on its own would mean the interleaving never happened.
 */
public class HeldMissGate implements CacheMissGate {

    public record Hold(int parties, AtomicInteger taken, CountDownLatch arrived, CountDownLatch release) {

        /** Waits until {@code parties} readers are held at the gate, each having missed the cache. */
        public void awaitArrivals() throws InterruptedException {
            if (!arrived.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException(arrived.getCount() + " of " + parties + " readers never missed the cache");
            }
        }

        public void open() {
            release.countDown();
        }
    }

    private volatile Hold hold;

    public Hold hold(int parties) {
        var h = new Hold(parties, new AtomicInteger(), new CountDownLatch(parties), new CountDownLatch(1));
        hold = h;
        return h;
    }

    public void disarm() {
        var h = hold;
        hold = null;
        if (h != null) h.open();
    }

    @Override
    public void afterMiss(String cacheKey) {
        var h = hold;
        if (h == null || h.taken().incrementAndGet() > h.parties()) return;
        h.arrived().countDown();
        try {
            if (!h.release().await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("the cache-miss gate was never opened");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted at the cache-miss gate", e);
        }
    }
}
