package com.engineeringwithspringboot.jobscheduler.schedule.runs;

import com.engineeringwithspringboot.jobscheduler.schedule.jobs.Job;
import java.time.Instant;

/**
 * One time a job runs. Job and due time name it, so writing the same run down twice is writing it once, and its id
 * leads straight to its item. {@code traceparent}: the trace of the request that created it, if one did.
 * {@code claimedUntil}: whoever wrote it down is about to send it, so until then a poll leaves it alone; null if it is
 * for a later poll to find.
 */
public record Run(String jobId, Instant due, String userId, String task, RunStatus status, int attempt, String error,
                  String traceparent, Instant claimedUntil) {

    public static Run of(Job job, Instant due, String traceparent) {
        return new Run(job.jobId(), due, job.userId(), job.task(), RunStatus.PENDING, 0, null, traceparent, null);
    }

    public Run claimed(Instant until) {
        return new Run(jobId, due, userId, task, status, attempt, error, traceparent, until);
    }

    public boolean claimedAt(Instant now) {
        return claimedUntil != null && claimedUntil.isAfter(now);
    }

    public String id() {
        return jobId + "@" + due.toEpochMilli();
    }
}
