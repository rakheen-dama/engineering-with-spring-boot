package com.engineeringwithspringboot.longrunningtasks.web;

import com.engineeringwithspringboot.longrunningtasks.export.ExportRequest;
import com.engineeringwithspringboot.longrunningtasks.export.ExportStrategy;
import com.engineeringwithspringboot.longrunningtasks.export.Job;
import com.engineeringwithspringboot.longrunningtasks.export.JobStore;
import com.engineeringwithspringboot.longrunningtasks.export.JobView;
import com.engineeringwithspringboot.longrunningtasks.export.Submission;
import com.engineeringwithspringboot.longrunningtasks.queue.JobQueue;
import com.engineeringwithspringboot.longrunningtasks.queue.QueuedExportStrategy;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ExportController {

    private final Map<String, ExportStrategy> strategies;
    private final Map<String, QueuedExportStrategy> queued = new LinkedHashMap<>();
    private final JobStore jobs;
    private final JobQueue queue;

    ExportController(Map<String, ExportStrategy> strategies, List<QueuedExportStrategy> queued, JobStore jobs,
                     JobQueue queue) {
        this.strategies = strategies;
        queued.forEach(s -> this.queued.put(s.key(), s));
        this.jobs = jobs;
        this.queue = queue;
    }

    record SubmitResponse(long jobId, Job.Status status, String result) {}

    /**
     * 200 with the result (episode 1), 202 with a job to poll, or 503 with {@code Retry-After}
     * (episode 6).
     */
    @PostMapping("/exports")
    ResponseEntity<?> submit(@RequestParam String strategy, @RequestBody ExportRequest request,
                             @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        return switch (strategy(strategy).submit(request, idempotencyKey)) {
            case Submission.Completed done ->
                    ResponseEntity.ok(new SubmitResponse(done.jobId(), Job.Status.COMPLETED, done.result()));
            // A repeated Idempotency-Key gets the existing job, which may have finished long ago:
            // report it as it is now.
            case Submission.Accepted accepted -> ResponseEntity.accepted()
                    .location(URI.create("/jobs/" + accepted.jobId()))
                    .body(jobs.find(accepted.jobId())
                            .map(job -> new SubmitResponse(job.id(), job.status(), job.result()))
                            .orElse(new SubmitResponse(accepted.jobId(), Job.Status.PENDING, null)));
            case Submission.Rejected rejected -> ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .header("Retry-After", Long.toString(rejected.retryAfter().toSeconds()))
                    .body(Map.of("error", "too many exports waiting, try again later"));
        };
    }

    @GetMapping("/jobs/{id}")
    ResponseEntity<JobView> job(@PathVariable long id) {
        return ResponseEntity.of(jobs.find(id));
    }

    /** Episode 4: the dead-letter queue. */
    @GetMapping("/dlq")
    List<JobView> deadLetters(@RequestParam String strategy) {
        return jobs.byStatus(strategy, Job.Status.DEAD, 100);
    }

    /** Episode 4: send a buried job back to the workers (the sweeper queues it). */
    @PostMapping("/jobs/{id}/redrive")
    ResponseEntity<Void> redrive(@PathVariable long id) {
        return jobs.redrive(id) ? ResponseEntity.accepted().build() : ResponseEntity.status(HttpStatus.CONFLICT).build();
    }

    record QueueDepth(String queue, long pending, long inflight) {}

    @GetMapping("/queues")
    List<QueueDepth> queues(@RequestParam String strategy) {
        var s = queued.get(strategy);
        if (s == null) {
            throw new IllegalArgumentException("not a queued strategy: " + strategy);
        }
        return s.pipeline().queues().stream()
                .map(q -> new QueueDepth(q.name(), queue.depth(strategy, q.name()), queue.inflight(strategy, q.name())))
                .toList();
    }

    /** The cheap request: one indexed query. */
    @GetMapping("/accounts/{id}/profile")
    JobStore.Profile profile(@PathVariable long id) {
        return jobs.profile(id);
    }

    private ExportStrategy strategy(String key) {
        var strategy = strategies.get(key);
        if (strategy == null) {
            throw new IllegalArgumentException("Unknown strategy '" + key + "'. Known: " + strategies.keySet());
        }
        return strategy;
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<Map<String, String>> badRequest(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
    }
}
