package com.engineeringwithspringboot.youtube.systemtests.support;

import com.engineeringwithspringboot.youtube.processing.ProcessingHooks;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The test's view into processing, shared by every processing instance of a system (one object, registered in each):
 * counts transcodes per video, the most that ran at once, and the workflow runs started. It can hold a transcode
 * (episode 4 stops the instance running it) and make the first transcode of a video wait for a second one to start
 * (episode 4 asks whether any two ever run at once).
 */
public final class Hooks implements ProcessingHooks {

    private final Map<String, AtomicInteger> started = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> finished = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> inFlight = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> peak = new ConcurrentHashMap<>();
    private final Map<String, List<String>> runs = new ConcurrentHashMap<>();

    private volatile Hold hold;
    private volatile Duration overlapWait = Duration.ZERO;

    /** Holds the {@code n}th transcode of a video (counting from 1) until released or interrupted. */
    private record Hold(String videoId, int n, CountDownLatch reached, CountDownLatch release) {
    }

    @Override
    public void workflowStarted(String videoId, String workflowId) {
        runs.computeIfAbsent(videoId, v -> new CopyOnWriteArrayList<>()).add(workflowId);
    }

    @Override
    public void transcodeStarting(String videoId, int chunk, String rung) throws InterruptedException {
        int n = counter(started, videoId).incrementAndGet();
        int now = counter(inFlight, videoId).incrementAndGet();
        counter(peak, videoId).accumulateAndGet(now, Math::max);
        try {
            var h = hold;
            if (h != null && h.videoId().equals(videoId) && h.n() == n) {
                h.reached().countDown();
                h.release().await();
            }
            if (n == 1 && !overlapWait.isZero()) {
                // Wait (bounded) for a second transcode of this video to start alongside this one.
                long deadline = System.nanoTime() + overlapWait.toNanos();
                while (peak(videoId) < 2 && System.nanoTime() < deadline) {
                    Thread.sleep(20);
                }
            }
        } catch (InterruptedException e) {
            counter(inFlight, videoId).decrementAndGet();
            throw e;
        }
    }

    @Override
    public void transcodeEnded(String videoId, int chunk, String rung, boolean succeeded) {
        counter(inFlight, videoId).decrementAndGet();
        if (succeeded) {
            counter(finished, videoId).incrementAndGet();
        }
    }

    /** Holds the {@code n}th transcode of the video; returns the latch it counts down when it gets there. */
    public CountDownLatch hold(String videoId, int n) {
        var h = new Hold(videoId, n, new CountDownLatch(1), new CountDownLatch(1));
        hold = h;
        return h.reached();
    }

    public void release() {
        var h = hold;
        hold = null;
        if (h != null) {
            h.release().countDown();
        }
    }

    /** The first transcode of every video waits up to {@code wait} for a second one to start. */
    public void waitForOverlap(Duration wait) {
        overlapWait = wait;
    }

    /** Transcodes started for the video (an ffmpeg run each), retried ones included. */
    public int transcodesStarted(String videoId) {
        return counter(started, videoId).get();
    }

    public int transcodesFinished(String videoId) {
        return counter(finished, videoId).get();
    }

    /** The most transcodes of the video that ran at once. */
    public int peak(String videoId) {
        return counter(peak, videoId).get();
    }

    /** Workflow runs started for the video, by workflow id. */
    public List<String> runs(String videoId) {
        return List.copyOf(runs.getOrDefault(videoId, List.of()));
    }

    public static boolean await(CountDownLatch latch, Duration within) throws InterruptedException {
        return latch.await(within.toMillis(), TimeUnit.MILLISECONDS);
    }

    private static AtomicInteger counter(Map<String, AtomicInteger> map, String videoId) {
        return map.computeIfAbsent(videoId, v -> new AtomicInteger());
    }
}
