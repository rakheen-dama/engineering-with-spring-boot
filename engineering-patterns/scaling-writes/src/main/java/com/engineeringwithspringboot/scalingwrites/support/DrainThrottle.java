package com.engineeringwithspringboot.scalingwrites.support;

import org.springframework.stereotype.Component;

/**
 * An explicit, documented demo knob (see CLAUDE.md). Caps how many events per second the
 * batch consumer applies, standing in for a database that cannot keep up. Episode 5 uses it
 * to create a sustained overload on a laptop. Off unless a test (or the demo endpoint) sets it.
 *
 * <p>The cap is shared by all consumer threads: each batch books its share of time on one
 * clock, then waits for it. Turning the throttle off cancels every booking: waiting threads
 * notice within 100 ms and carry on at full speed.
 */
@Component
public class DrainThrottle {

    private static final long SLICE_NANOS = 100_000_000;

    private volatile long eventsPerSecond;                 // 0 = off
    private long nextFreeNanos = Long.MIN_VALUE;           // System.nanoTime() may be negative

    public void limit(long eventsPerSecond) {
        this.eventsPerSecond = eventsPerSecond;
    }

    public synchronized void off() {
        this.eventsPerSecond = 0;
        this.nextFreeNanos = Long.MIN_VALUE;
    }

    public long limit() {
        return eventsPerSecond;
    }

    /** Called by the consumer before applying a batch. */
    public void pace(int events) {
        long limit = eventsPerSecond;
        if (limit <= 0 || events == 0) return;
        long wakeAt;
        synchronized (this) {
            nextFreeNanos = Math.max(nextFreeNanos, System.nanoTime()) + events * 1_000_000_000L / limit;
            wakeAt = nextFreeNanos;
        }
        long remaining;
        while (eventsPerSecond > 0 && (remaining = wakeAt - System.nanoTime()) > 0) {
            long slice = Math.min(remaining, SLICE_NANOS);
            try {
                Thread.sleep(slice / 1_000_000, (int) (slice % 1_000_000));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }
}
