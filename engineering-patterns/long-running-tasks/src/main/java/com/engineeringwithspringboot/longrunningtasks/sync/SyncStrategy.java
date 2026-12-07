package com.engineeringwithspringboot.longrunningtasks.sync;

import com.engineeringwithspringboot.longrunningtasks.export.ExportRequest;
import com.engineeringwithspringboot.longrunningtasks.export.ExportStrategy;
import com.engineeringwithspringboot.longrunningtasks.export.JobStore;
import com.engineeringwithspringboot.longrunningtasks.export.Renderer;
import com.engineeringwithspringboot.longrunningtasks.export.Submission;
import org.springframework.stereotype.Component;

/**
 * Episode 1, the naive version: render the export inside the request and return it.
 *
 * <p>It is correct, and for a short export it is fine. For a long one the caller (or the load
 * balancer in front of us) gives up before we answer. We do not notice: the render carries on,
 * the "export ready" notification goes out, and the user, who saw an error, clicks again and
 * starts the whole render a second time.
 */
@Component("sync")
public class SyncStrategy implements ExportStrategy {

    private final JobStore jobs;
    private final Renderer renderer;

    public SyncStrategy(JobStore jobs, Renderer renderer) {
        this.jobs = jobs;
        this.renderer = renderer;
    }

    @Override
    public Submission submit(ExportRequest request, String idempotencyKey) {
        var job = jobs.createRunning("sync", request);
        String result = renderer.render(job, null); // seconds of CPU, on the request thread
        jobs.complete(job.id(), result);
        return new Submission.Completed(job.id(), result);
    }
}
