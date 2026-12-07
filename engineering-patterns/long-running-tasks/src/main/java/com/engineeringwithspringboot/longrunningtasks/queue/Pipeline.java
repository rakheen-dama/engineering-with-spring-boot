package com.engineeringwithspringboot.longrunningtasks.queue;

import java.util.List;

/**
 * What a queued strategy does about each failure mode. Each episode's strategy is the previous
 * one plus one change, which reads as one {@code with...} call in its constructor.
 *
 * @param sweeper           episode 2: re-push jobs that were saved but never reached the queue
 * @param liveness          episode 3: how a dead worker is noticed
 * @param maxAttempts       episode 4: attempts before a job is buried ({@link Integer#MAX_VALUE} = never)
 * @param dedupeSubmissions episode 5: one job per idempotency key
 * @param queues            episode 7: the queues and their workers (one queue before that)
 */
public record Pipeline(boolean sweeper, Liveness liveness, int maxAttempts, boolean dedupeSubmissions,
                       List<QueueSpec> queues) {

    public static final String DEFAULT_QUEUE = "default";

    /** Episode 2 without the sweeper: save the job, push its id, return. */
    public static Pipeline basic(int workers) {
        return new Pipeline(false, Liveness.NONE, Integer.MAX_VALUE, false, List.of(QueueSpec.of(DEFAULT_QUEUE, workers)));
    }

    public Pipeline withSweeper() {
        return new Pipeline(true, liveness, maxAttempts, dedupeSubmissions, queues);
    }

    public Pipeline withLiveness(Liveness liveness) {
        return new Pipeline(sweeper, liveness, maxAttempts, dedupeSubmissions, queues);
    }

    public Pipeline withMaxAttempts(int maxAttempts) {
        return new Pipeline(sweeper, liveness, maxAttempts, dedupeSubmissions, queues);
    }

    public Pipeline withDedupedSubmissions() {
        return new Pipeline(sweeper, liveness, maxAttempts, true, queues);
    }

    public Pipeline withQueues(QueueSpec... queues) {
        return new Pipeline(sweeper, liveness, maxAttempts, dedupeSubmissions, List.of(queues));
    }

    public QueueSpec queue(String name) {
        return queues.stream().filter(q -> q.name().equals(name)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("no queue " + name));
    }
}
