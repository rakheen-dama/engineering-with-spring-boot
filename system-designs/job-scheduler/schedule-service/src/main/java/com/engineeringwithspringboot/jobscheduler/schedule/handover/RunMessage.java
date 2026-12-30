package com.engineeringwithspringboot.jobscheduler.schedule.handover;

import com.engineeringwithspringboot.jobscheduler.schedule.jobs.Job;
import com.engineeringwithspringboot.jobscheduler.schedule.jobs.JobSchedule.Overlap;
import com.engineeringwithspringboot.jobscheduler.schedule.runs.Run;
import java.time.Instant;

/** What a worker gets (contracts/events/run.schema.json): all it needs, so it never asks schedule-service. */
public record RunMessage(String runId, String jobId, String userId, String task, String parameters, Instant due,
                         Overlap overlap) {

    static RunMessage of(Run run, Job job, Overlap overlap) {
        return new RunMessage(run.id(), run.jobId(), run.userId(), run.task(), job.parameters(), run.due(),
                overlap);
    }
}
