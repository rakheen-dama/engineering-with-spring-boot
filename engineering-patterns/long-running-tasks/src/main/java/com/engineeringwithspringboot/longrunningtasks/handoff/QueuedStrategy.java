package com.engineeringwithspringboot.longrunningtasks.handoff;

import com.engineeringwithspringboot.longrunningtasks.queue.Pipeline;
import com.engineeringwithspringboot.longrunningtasks.queue.QueueParts;
import com.engineeringwithspringboot.longrunningtasks.queue.QueuedExportStrategy;
import org.springframework.stereotype.Component;

/**
 * Episode 2: the same, plus a sweeper. The job row doubles as an outbox: a {@code PENDING} job
 * that was never marked enqueued gets pushed again. Gap: a worker that dies holding a job holds
 * it forever (episode 3).
 */
@Component("queued")
public class QueuedStrategy extends QueuedExportStrategy {

    public QueuedStrategy(QueueParts parts) {
        super("queued", parts, Pipeline.basic(parts.properties().workers().perQueue()).withSweeper());
    }
}
