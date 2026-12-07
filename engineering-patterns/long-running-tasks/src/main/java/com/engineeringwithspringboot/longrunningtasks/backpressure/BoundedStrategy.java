package com.engineeringwithspringboot.longrunningtasks.backpressure;

import com.engineeringwithspringboot.longrunningtasks.export.Submission;
import com.engineeringwithspringboot.longrunningtasks.idempotent.IdempotentStrategy;
import com.engineeringwithspringboot.longrunningtasks.queue.Pipeline;
import com.engineeringwithspringboot.longrunningtasks.queue.QueueParts;
import com.engineeringwithspringboot.longrunningtasks.queue.QueuedExportStrategy;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Episode 6: backpressure. Before saving a job, look at how many are already waiting. Above
 * {@code max-pending}, answer 503 with {@code Retry-After} and save nothing. The queue stays
 * far below Redis's memory limit, so it keeps working.
 *
 * <p>The check and the push are not atomic: concurrent requests can each see room and all get
 * in, so the queue can pass the limit by about the number of concurrent requests. Keep the limit
 * well below what memory allows. Gap: one queue for 5-second and 5-hour jobs (episode 7).
 */
@Component("bounded")
public class BoundedStrategy extends QueuedExportStrategy {

    @Autowired
    public BoundedStrategy(QueueParts parts) {
        this("bounded", parts, IdempotentStrategy.pipeline(parts));
    }

    protected BoundedStrategy(String key, QueueParts parts, Pipeline pipeline) {
        super(key, parts, pipeline);
    }

    @Override
    protected Optional<Submission> admit(String queue) {
        var bounded = parts.properties().bounded();
        if (parts.queue().depth(key(), queue) >= bounded.maxPending()) {
            return Optional.of(new Submission.Rejected(bounded.retryAfter()));
        }
        return Optional.empty();
    }
}
