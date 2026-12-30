package com.engineeringwithspringboot.jobscheduler.worker.run;

import java.time.Instant;

/** What there is to do (contracts/events/run.schema.json). {@code parameters} is JSON; no {@code overlap} means allow. */
public record RunMessage(String runId, String jobId, String userId, String task, String parameters, Instant due,
                         Overlap overlap) {

    public enum Overlap { ALLOW, SKIP }
}
