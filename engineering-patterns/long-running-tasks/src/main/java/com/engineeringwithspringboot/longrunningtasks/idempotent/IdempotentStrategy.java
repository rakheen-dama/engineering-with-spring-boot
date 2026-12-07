package com.engineeringwithspringboot.longrunningtasks.idempotent;

import com.engineeringwithspringboot.longrunningtasks.queue.Liveness;
import com.engineeringwithspringboot.longrunningtasks.queue.Pipeline;
import com.engineeringwithspringboot.longrunningtasks.queue.QueueParts;
import com.engineeringwithspringboot.longrunningtasks.queue.QueuedExportStrategy;
import org.springframework.stereotype.Component;

/**
 * Episode 5: an {@code Idempotency-Key} header names the user's action. A unique index on
 * {@code (strategy, idempotency_key)} turns the second and third click into "here is the job
 * you already have". The work is also safe to run twice: only the first worker to finish a job
 * may complete it and notify the user (see {@code JobStore.complete}).
 * Gap: nothing limits how much work we accept (episode 6).
 */
@Component("idempotent")
public class IdempotentStrategy extends QueuedExportStrategy {

    public IdempotentStrategy(QueueParts parts) {
        super("idempotent", parts, pipeline(parts));
    }

    /** Episodes 6 and 8 build on this pipeline. */
    public static Pipeline pipeline(QueueParts parts) {
        return Pipeline.basic(parts.properties().workers().perQueue()).withSweeper()
                .withLiveness(Liveness.HEARTBEAT).withMaxAttempts(parts.properties().maxAttempts())
                .withDedupedSubmissions();
    }
}
