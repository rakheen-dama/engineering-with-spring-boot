package com.engineeringwithspringboot.cdc;

import com.engineeringwithspringboot.cdc.migration.MigrationHook;
import com.engineeringwithspringboot.cdc.profiles.InvalidationHook;
import com.engineeringwithspringboot.cdc.search.CatalogHook;
import com.engineeringwithspringboot.cdc.search.SyncHook;
import com.engineeringwithspringboot.cdc.shipping.DeliveryHook;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.test.context.TestComponent;

/** Test-only implementations of the production seams: crash a write, or hold it until released. */
@TestComponent
public class Faults implements CatalogHook, SyncHook, MigrationHook, DeliveryHook, InvalidationHook {

    public static class SimulatedCrash extends RuntimeException {
        public SimulatedCrash(String what) {
            super("simulated crash: " + what);
        }
    }

    /** A paused piece of work: {@link #awaitReached()} until it gets there, then {@link #release()} it. */
    public static final class Hold {
        private final CountDownLatch reached = new CountDownLatch(1);
        private final CountDownLatch go = new CountDownLatch(1);

        public void awaitReached() throws InterruptedException {
            if (!reached.await(20, TimeUnit.SECONDS)) throw new AssertionError("the held work never got there");
        }

        public void release() {
            go.countDown();
        }

        void block() {
            reached.countDown();
            try {
                if (!go.await(30, TimeUnit.SECONDS)) throw new IllegalStateException("hold never released");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private volatile Runnable whileStarting;
    private volatile String crashAfterHandling;   // "consumer:orderId"
    private volatile long holdInvalidationOf = -1;
    private volatile Hold invalidationHold;
    private volatile String crashIndex;   // "index:productId:version"
    private volatile long holdCommitOf = -1;
    private volatile Hold commitHold;

    public void reset() {
        crashAfterHandling = null;
        holdInvalidationOf = -1;
        if (invalidationHold != null) invalidationHold.release();
        invalidationHold = null;
        whileStarting = null;
        crashIndex = null;
        holdCommitOf = -1;
        if (commitHold != null) commitHold.release();
        commitHold = null;
    }

    // ── episodes 1-3 ──────────────────────────────────────────────────────

    /** The next attempt to write this product version to this index dies, once. */
    public void crashBeforeIndexing(String index, long productId, long version) {
        crashIndex = index + ":" + productId + ":" + version;
    }

    @Override
    public void beforeIndex(String index, long productId, long version) {
        if ((index + ":" + productId + ":" + version).equals(crashIndex)) {
            crashIndex = null;
            throw new SimulatedCrash("before indexing product " + productId + " v" + version);
        }
    }

    /** The next repricing of this product stops inside its transaction, after the UPDATE, before COMMIT. */
    public Hold holdCommit(long productId) {
        commitHold = new Hold();
        holdCommitOf = productId;
        return commitHold;
    }

    @Override
    public void beforeCommit(long productId, long version) {
        var hold = commitHold;
        if (productId == holdCommitOf && hold != null) {
            holdCommitOf = -1;
            hold.block();
        }
    }

    // ── episode 5 ─────────────────────────────────────────────────────────

    /** The application's writes that land while a migration is starting (see {@link MigrationHook}). */
    public void runWhileStarting(Runnable writes) {
        whileStarting = writes;
    }

    @Override
    public void whileStarting() {
        var writes = whileStarting;
        whileStarting = null;
        if (writes != null) writes.run();
    }

    // ── episode 6 ─────────────────────────────────────────────────────────

    /** The consumer dies once, right after queueing this order's email and before Kafka records the offset. */
    public void crashAfterHandling(String consumer, long orderId) {
        crashAfterHandling = consumer + ":" + orderId;
    }

    @Override
    public void afterHandled(String consumer, long orderId) {
        if ((consumer + ":" + orderId).equals(crashAfterHandling)) {
            crashAfterHandling = null;
            throw new SimulatedCrash(consumer + " after queueing the email for order " + orderId);
        }
    }

    // ── episode 7 ─────────────────────────────────────────────────────────

    /** The CDC invalidator stops before deleting this profile's key, until released. */
    public Hold holdInvalidation(long profileId) {
        invalidationHold = new Hold();
        holdInvalidationOf = profileId;
        return invalidationHold;
    }

    @Override
    public void beforeInvalidate(long profileId) {
        var hold = invalidationHold;
        if (profileId == holdInvalidationOf && hold != null) {
            holdInvalidationOf = -1;
            hold.block();
        }
    }
}
