package com.engineeringwithspringboot.topk.systemtests.support;

import com.engineeringwithspringboot.topk.counter.consume.Flush;
import com.engineeringwithspringboot.topk.counter.consume.FlushHooks;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * counter-service's flush seam. Once {@link #arm armed}, the next flush that commits makes the consumer stop dead
 * right after its transaction, before anything else happens: as if the process were killed there.
 */
public final class CrashAfterCommit implements FlushHooks {

    private volatile boolean armed;
    private final CountDownLatch crashed = new CountDownLatch(1);

    public void arm() {
        armed = true;
    }

    @Override
    public void afterCommit(Flush flush) {
        if (armed) {
            armed = false;
            crashed.countDown();
            throw new Crash("after committing " + flush.deltas().views() + " views on shard " + flush.shard());
        }
    }

    public boolean awaitCrash() throws InterruptedException {
        return crashed.await(30, TimeUnit.SECONDS);
    }
}
