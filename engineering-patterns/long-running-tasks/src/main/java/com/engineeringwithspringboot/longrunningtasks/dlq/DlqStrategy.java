package com.engineeringwithspringboot.longrunningtasks.dlq;

import com.engineeringwithspringboot.longrunningtasks.queue.Liveness;
import com.engineeringwithspringboot.longrunningtasks.queue.Pipeline;
import com.engineeringwithspringboot.longrunningtasks.queue.QueueParts;
import com.engineeringwithspringboot.longrunningtasks.queue.QueuedExportStrategy;
import org.springframework.stereotype.Component;

/**
 * Episode 4: a dead-letter queue. Attempts are counted when a worker claims a job, because a
 * crash never reports a failure. A job that has had {@code max-attempts} goes to {@code DEAD}
 * instead of back to a worker, where a person can look at it ({@code GET /dlq}) and send it
 * back ({@code POST /jobs/{id}/redrive}) once the bug is fixed.
 * Gap: a user who clicks three times gets three exports (episode 5).
 */
@Component("dlq")
public class DlqStrategy extends QueuedExportStrategy {

    public DlqStrategy(QueueParts parts) {
        super("dlq", parts, Pipeline.basic(parts.properties().workers().perQueue()).withSweeper()
                .withLiveness(Liveness.HEARTBEAT).withMaxAttempts(parts.properties().maxAttempts()));
    }
}
