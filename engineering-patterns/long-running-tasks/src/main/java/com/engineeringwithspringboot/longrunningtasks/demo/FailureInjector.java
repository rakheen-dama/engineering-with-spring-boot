package com.engineeringwithspringboot.longrunningtasks.demo;

import com.engineeringwithspringboot.longrunningtasks.export.Job;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/**
 * Demo-only knobs. Production code calls the hooks below at the points where a real system can
 * die or stall; they do nothing unless a test (or a demo) arms them. Failures are keyed by
 * account id, so a test only ever breaks its own jobs.
 */
@Component
public class FailureInjector {

    private final Set<Long> crashAfterCommit = ConcurrentHashMap.newKeySet();
    private final Map<Long, CrashWhileRendering> crashWhileRendering = new ConcurrentHashMap<>();
    private final AtomicInteger relayCrashes = new AtomicInteger();
    private final Map<Long, Integer> relayPushes = new ConcurrentHashMap<>();
    private volatile boolean countingRelayPushes;
    private volatile boolean workersStalled;

    private record CrashWhileRendering(int page, AtomicInteger remaining) {}

    // ── Episode 2: the web process dies after the job row commits, before the id reaches the queue.

    public void crashAfterCommit(long accountId) {
        crashAfterCommit.add(accountId);
    }

    public void afterCommit(long accountId) {
        if (crashAfterCommit.remove(accountId)) {
            throw new SimulatedCrash("after the job was saved, before it was queued");
        }
    }

    // ── Episodes 3-4: the worker process dies while rendering page {@code page}, {@code times} times.

    public void crashWhileRendering(long accountId, int page, int times) {
        crashWhileRendering.put(accountId, new CrashWhileRendering(page, new AtomicInteger(times)));
    }

    public void duringRender(Job job, int page) {
        var crash = crashWhileRendering.get(job.accountId());
        if (crash != null && crash.page() == page && crash.remaining().getAndDecrement() > 0) {
            throw new SimulatedCrash("worker rendering job " + job.id() + ", page " + page);
        }
    }

    // ── Episodes 6, 8: a slow database stalls every worker; jobs keep arriving.

    public void stallWorkers() {
        workersStalled = true;
    }

    public synchronized void releaseWorkers() {
        workersStalled = false;
        notifyAll();
    }

    /** Workers call this before taking a job. */
    public synchronized void awaitWorkersReleased() throws InterruptedException {
        while (workersStalled) {
            wait();
        }
    }

    // ── Episode 8: the relay dies after pushing to Redis, before committing the Kafka offset.

    /** Also starts counting relay pushes per job, until {@link #reset()}, so a test can see the redelivery. */
    public void crashRelayAfterPush(int times) {
        countingRelayPushes = true;
        relayCrashes.set(times);
    }

    /**
     * How often the relay pushed this job's id to Redis since {@link #crashRelayAfterPush} armed
     * the counter: 2 means a redelivered record was pushed again.
     */
    public int relayPushes(long jobId) {
        return relayPushes.getOrDefault(jobId, 0);
    }

    public void afterRelayPush(long jobId) {
        if (countingRelayPushes) {
            relayPushes.merge(jobId, 1, Integer::sum); // only while a test is watching: no growth in normal runs
        }
        if (relayCrashes.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
            throw new IllegalStateException("simulated relay crash: pushed to Redis, offset not committed");
        }
    }

    public void reset() {
        crashAfterCommit.clear();
        crashWhileRendering.clear();
        relayCrashes.set(0);
        countingRelayPushes = false;
        relayPushes.clear();
        releaseWorkers();
    }
}
