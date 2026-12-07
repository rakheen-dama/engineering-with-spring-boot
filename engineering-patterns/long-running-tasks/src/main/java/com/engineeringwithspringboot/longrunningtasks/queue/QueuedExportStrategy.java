package com.engineeringwithspringboot.longrunningtasks.queue;

import com.engineeringwithspringboot.longrunningtasks.export.ExportRequest;
import com.engineeringwithspringboot.longrunningtasks.export.ExportStrategy;
import com.engineeringwithspringboot.longrunningtasks.export.JobStore;
import com.engineeringwithspringboot.longrunningtasks.export.Submission;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Accept quickly, work later. The request does three cheap things and returns:
 * <ol>
 *   <li>save a {@code PENDING} job row in Postgres;</li>
 *   <li>push the job's id onto a queue;</li>
 *   <li>answer {@code 202} with the job id.</li>
 * </ol>
 * {@link Worker}s pick the id up and do the slow part. Steps 1 and 2 write to two systems, so a
 * crash in between leaves a saved job that no worker will ever see. That is what the sweeper
 * (episode 2) is for.
 *
 * <p>Subclasses change one thing each: the {@link Pipeline}, or one of the three hooks below.
 */
public abstract class QueuedExportStrategy implements ExportStrategy {

    private static final Logger log = LoggerFactory.getLogger(QueuedExportStrategy.class);

    private final String key;
    private final Pipeline pipeline;
    protected final QueueParts parts;

    protected QueuedExportStrategy(String key, QueueParts parts, Pipeline pipeline) {
        this.key = key;
        this.parts = parts;
        this.pipeline = pipeline;
    }

    public String key() {
        return key;
    }

    public Pipeline pipeline() {
        return pipeline;
    }

    @Override
    public Submission submit(ExportRequest request, String idempotencyKey) {
        String queue = route(request);
        Optional<Submission> refusal = admit(queue);
        if (refusal.isPresent()) {
            return refusal.get();
        }
        var job = pipeline.dedupeSubmissions() && idempotencyKey != null
                ? parts.jobs().createOnce(key, request, queue, idempotencyKey)
                : new JobStore.Created(parts.jobs().create(key, request, queue), true);
        if (job.isNew()) {
            parts.failures().afterCommit(request.accountId()); // demo knob: die before the hand-off
            handOff(queue, job.id());
        }
        return new Submission.Accepted(job.id());
    }

    /**
     * Push the id and record that it was pushed. Also used by the {@link Sweeper}.
     *
     * @return false if the push failed and the sweeper will try again later
     */
    public boolean handOff(String queue, long jobId) {
        try {
            dispatch(queue, jobId);
        } catch (RuntimeException e) {
            if (!pipeline.sweeper()) {
                throw e; // nobody will ever push this job again
            }
            log.warn("[{}] job {} is saved but not queued yet ({}); the sweeper will retry", key, jobId, e.toString());
            return false;
        }
        parts.jobs().markEnqueued(jobId);
        return true;
    }

    /** Episode 7: which queue a new job goes to. */
    protected String route(ExportRequest request) {
        return Pipeline.DEFAULT_QUEUE;
    }

    /** Episode 6: a reason to refuse the job before saving it. */
    protected Optional<Submission> admit(String queue) {
        return Optional.empty();
    }

    /** Episode 8: how the id travels to the workers. Straight onto the Redis queue, until then. */
    protected void dispatch(String queue, long jobId) {
        parts.queue().push(key, queue, jobId);
    }
}
