package com.engineeringwithspringboot.showcase.topk.toptitles.figures;

import com.engineeringwithspringboot.showcase.topk.toptitles.redis.Redis;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Deadline;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Refused;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Refused.Code;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * Lists of a thousand titles take time and memory to read and to write, so only a few are worked on at once, first come, first
 * served. All at once they would only keep each other from being ready. Whoever would wait longer than a second for a place is
 * told to come again, and nobody is kept until the gateway gives up (2 s).
 */
final class Places {

    private static final Duration FOR_A_PLACE = Duration.ofSeconds(1);
    private static final Duration IN_ALL = Duration.ofMillis(1_700);

    private final Semaphore free;

    Places(int atOnce) {
        free = new Semaphore(atOnce, true);
    }

    <T> T take(Function<Deadline, T> work) {
        var deadline = Deadline.in(IN_ALL);
        try {
            if (!free.tryAcquire(FOR_A_PLACE.toMillis(), TimeUnit.MILLISECONDS)) {
                throw new Refused(Code.BUSY);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Refused(Code.BUSY);
        }
        try {
            return work.apply(deadline);
        } catch (Redis.Away e) {
            throw deadline.passed() ? new Refused(Code.BUSY) : e;            // Redis had less time than it may take
        } finally {
            free.release();
        }
    }
}
