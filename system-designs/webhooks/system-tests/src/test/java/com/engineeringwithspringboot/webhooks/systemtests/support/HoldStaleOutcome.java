package com.engineeringwithspringboot.webhooks.systemtests.support;

import com.engineeringwithspringboot.webhooks.delivery.pipeline.AttemptHook;
import com.engineeringwithspringboot.webhooks.delivery.pipeline.Claimed;
import com.engineeringwithspringboot.webhooks.delivery.pipeline.Outcome;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A seam in delivery-service: the first attempt that gets a 410 stalls before recording it, until released. Its
 * lease runs out meanwhile, another worker sends the delivery again, and then the stalled worker wakes up late.
 */
public final class HoldStaleOutcome implements AttemptHook {

    private final AtomicBoolean held = new AtomicBoolean();
    private final CountDownLatch release = new CountDownLatch(1);
    private final CountDownLatch holding = new CountDownLatch(1);

    @Override
    public void afterResponse(Claimed delivery, Outcome outcome) {
        if (outcome.gone() && held.compareAndSet(false, true)) {
            holding.countDown();
            try {
                release.await(60, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public boolean holding() {
        return holding.getCount() == 0;
    }

    public void release() {
        release.countDown();
    }
}
