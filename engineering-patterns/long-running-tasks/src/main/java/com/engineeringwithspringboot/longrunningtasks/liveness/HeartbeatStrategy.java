package com.engineeringwithspringboot.longrunningtasks.liveness;

import com.engineeringwithspringboot.longrunningtasks.queue.Liveness;
import com.engineeringwithspringboot.longrunningtasks.queue.Pipeline;
import com.engineeringwithspringboot.longrunningtasks.queue.QueueParts;
import com.engineeringwithspringboot.longrunningtasks.queue.QueuedExportStrategy;
import org.springframework.stereotype.Component;

/**
 * Episode 3: a short lease that a living worker keeps renewing (every {@code heartbeat-interval},
 * well inside {@code lease}). A dead worker stops renewing, so its job comes back within one
 * lease; a slow but living one never loses its job. The lease length is the trade-off: shorter
 * notices deaths sooner, but a pause longer than the lease (a long GC, a frozen VM) still looks
 * like a death. Gap: a job that kills every worker that takes it is retried forever (episode 4).
 */
@Component("heartbeat")
public class HeartbeatStrategy extends QueuedExportStrategy {

    public HeartbeatStrategy(QueueParts parts) {
        super("heartbeat", parts,
                Pipeline.basic(parts.properties().workers().perQueue()).withSweeper().withLiveness(Liveness.HEARTBEAT));
    }
}
