package com.engineeringwithspringboot.longrunningtasks.queue;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Episode 3: hand out again every job whose lease ran out. The queue cannot tell a dead worker
 * from a slow one; all it sees is a lease that was not renewed in time.
 */
@Component
class Reaper {

    private static final Logger log = LoggerFactory.getLogger(Reaper.class);

    private final JobQueue queue;

    Reaper(JobQueue queue) {
        this.queue = queue;
    }

    void reap(QueuedExportStrategy strategy) {
        if (strategy.pipeline().liveness() == Liveness.NONE) {
            return;
        }
        for (var spec : strategy.pipeline().queues()) {
            var ids = queue.reap(strategy.key(), spec.name());
            if (!ids.isEmpty()) {
                log.info("[{}] lease ran out for {}: back on the {} queue", strategy.key(), ids, spec.name());
            }
        }
    }
}
