package com.engineeringwithspringboot.longrunningtasks.liveness;

import com.engineeringwithspringboot.longrunningtasks.queue.Liveness;
import com.engineeringwithspringboot.longrunningtasks.queue.Pipeline;
import com.engineeringwithspringboot.longrunningtasks.queue.QueueParts;
import com.engineeringwithspringboot.longrunningtasks.queue.QueuedExportStrategy;
import org.springframework.stereotype.Component;

/**
 * Episode 3, first try: a visibility timeout. Taking a job grants a lease; the reaper hands out
 * again any job whose lease ran out. A dead worker's job now finishes. But the lease is set once,
 * and a healthy worker on a job longer than the lease looks exactly like a dead one: the job is
 * handed out again while it is still running, and rendered twice.
 */
@Component("fixed-lease")
public class FixedLeaseStrategy extends QueuedExportStrategy {

    public FixedLeaseStrategy(QueueParts parts) {
        super("fixed-lease", parts,
                Pipeline.basic(parts.properties().workers().perQueue()).withSweeper().withLiveness(Liveness.FIXED_LEASE));
    }
}
