package com.engineeringwithspringboot.longrunningtasks.queue;

import java.time.Duration;

/**
 * One queue and the workers that serve it.
 *
 * @param maxRunTime episode 7: a job still running after this long is stopped ({@code null} = no limit)
 * @param overflowTo the queue such a job is moved to
 */
public record QueueSpec(String name, int workers, Duration maxRunTime, String overflowTo) {

    public static QueueSpec of(String name, int workers) {
        return new QueueSpec(name, workers, null, null);
    }
}
