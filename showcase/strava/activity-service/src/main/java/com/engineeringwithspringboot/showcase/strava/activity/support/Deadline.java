package com.engineeringwithspringboot.showcase.strava.activity.support;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * When a request must have its answer. The gateway gives up after 5 s, and a request may ask several shards and storage, each
 * with limits of its own: none of them may wait longer than what is left of the whole. It is one limit for all the work, before
 * and after the body is read. Jobs have no deadline.
 */
public final class Deadline {

    public static final Duration REQUEST = Duration.ofMillis(4_500);
    private static final Duration JOB = Duration.ofSeconds(30);          // for one question: a job isn't waited for
    private static final ScopedValue<Deadline> CURRENT = ScopedValue.newInstance();

    private volatile long end;

    public Deadline(Duration allowed) {
        end = System.nanoTime() + allowed.toNanos();
    }

    /** This long was spent waiting for the phone to send the body: that doesn't count, and nobody's patience has begun yet. */
    public static void waitedForBody(long nanos) {
        var deadline = current();
        if (deadline != null) {
            deadline.end = deadline.end + nanos;
        }
    }

    /** The one this thread works under, or null. */
    public static Deadline current() {
        return CURRENT.isBound() ? CURRENT.get() : null;
    }

    /** At least 1, so that it never reads as "no limit". */
    public static long millisLeft() {
        var deadline = current();
        return deadline == null ? JOB.toMillis() : Math.max(1, TimeUnit.NANOSECONDS.toMillis(deadline.end - System.nanoTime()));
    }

    public static <T, X extends Throwable> T within(Deadline deadline, ScopedValue.CallableOp<T, X> work) throws X {
        return deadline == null ? work.call() : ScopedValue.where(CURRENT, deadline).call(work);
    }
}
