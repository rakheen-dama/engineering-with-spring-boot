package com.engineeringwithspringboot.topk.systemtests.support;

import com.engineeringwithspringboot.topk.reads.CacheMissHook;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * topk-service's cache-miss seam. Once {@link #arm armed}, holds each reader that missed until {@code parties} have
 * missed (or a time limit passes, kept under the gateway's read timeout), then lets them all ask counter-service
 * together: the window-rollover stampede, built rather than hoped for. Unarmed, it holds nobody.
 */
public final class HeldMisses implements CacheMissHook {

    private final Duration limit;
    private volatile CountDownLatch missed;

    public HeldMisses(Duration limit) {
        this.limit = limit;
    }

    public void arm(int parties) {
        missed = new CountDownLatch(parties);
    }

    @Override
    public void afterMiss(String key) {
        var latch = missed;
        if (latch == null) {
            return;
        }
        latch.countDown();
        try {
            latch.await(limit.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
