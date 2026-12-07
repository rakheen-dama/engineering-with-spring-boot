package com.engineeringwithspringboot.longrunningtasks.queue;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Episode 2: the job row is the outbox. A {@code PENDING} job saved more than {@code age} ago
 * that was never marked enqueued did not reach the queue (the web process died, or the queue
 * was down). Push it again. If the first push did happen and only the mark was lost, the id is
 * now queued twice; a worker that takes the second copy finds the job is not claimable and drops it.
 */
@Component
class Sweeper {

    private static final Logger log = LoggerFactory.getLogger(Sweeper.class);

    private final QueueParts parts;
    private final TransactionTemplate tx;

    Sweeper(QueueParts parts, TransactionTemplate tx) {
        this.parts = parts;
        this.tx = tx;
    }

    void sweep(QueuedExportStrategy strategy) {
        if (!strategy.pipeline().sweeper()) {
            return;
        }
        tx.executeWithoutResult(status -> {
            for (var job : parts.jobs().lockNotEnqueued(strategy.key(), parts.properties().sweeper().age(), 100)) {
                log.info("[{}] job {} was saved but never queued: queuing it now", strategy.key(), job.id());
                if (!strategy.handOff(job.queue(), job.id())) {
                    return; // the queue is still down; try the rest next time
                }
            }
        });
    }
}
