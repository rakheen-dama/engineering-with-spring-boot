package com.engineeringwithspringboot.longrunningtasks.mixed;

import com.engineeringwithspringboot.longrunningtasks.backpressure.BoundedStrategy;
import com.engineeringwithspringboot.longrunningtasks.export.ExportRequest;
import com.engineeringwithspringboot.longrunningtasks.idempotent.IdempotentStrategy;
import com.engineeringwithspringboot.longrunningtasks.queue.QueueParts;
import com.engineeringwithspringboot.longrunningtasks.queue.QueueSpec;
import org.springframework.stereotype.Component;

/**
 * Episode 7: a fast queue and a slow queue, each with its own workers, so a few long exports
 * cannot hold up every short one (head-of-line blocking). Jobs are routed by the one thing we
 * know up front, their size. A size can lie, so a job still running on the fast queue after
 * {@code fast-max-run} is stopped and moved to the slow one. The work it did is thrown away;
 * that is the price of a wrong guess.
 */
@Component("split-queues")
public class SplitQueuesStrategy extends BoundedStrategy {

    public static final String FAST = "fast";
    public static final String SLOW = "slow";

    public SplitQueuesStrategy(QueueParts parts) {
        super("split-queues", parts, IdempotentStrategy.pipeline(parts).withQueues(
                new QueueSpec(FAST, parts.properties().split().fastWorkers(), parts.properties().split().fastMaxRun(), SLOW),
                QueueSpec.of(SLOW, parts.properties().split().slowWorkers())));
    }

    @Override
    protected String route(ExportRequest request) {
        return request.pages() <= parts.properties().split().fastMaxPages() ? FAST : SLOW;
    }
}
