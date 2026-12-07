package com.engineeringwithspringboot.longrunningtasks.handoff;

import com.engineeringwithspringboot.longrunningtasks.queue.Pipeline;
import com.engineeringwithspringboot.longrunningtasks.queue.QueueParts;
import com.engineeringwithspringboot.longrunningtasks.queue.QueuedExportStrategy;
import org.springframework.stereotype.Component;

/**
 * Episode 2, first try: save the job, push its id to Redis, return 202. Requests are fast again.
 * But "save" and "push" are two writes to two systems. Die between them and the job is saved,
 * {@code PENDING}, and on no queue: no worker will ever see it.
 */
@Component("queued-no-sweeper")
public class QueuedNoSweeperStrategy extends QueuedExportStrategy {

    public QueuedNoSweeperStrategy(QueueParts parts) {
        super("queued-no-sweeper", parts, Pipeline.basic(parts.properties().workers().perQueue()));
    }
}
