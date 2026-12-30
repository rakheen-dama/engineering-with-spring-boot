package com.engineeringwithspringboot.jobscheduler.schedule.jobs;

import java.time.Duration;
import java.time.Instant;

/**
 * When a job runs: once, {@code at} a time, or again and again by a {@code cron} expression in a time {@code zone}.
 * {@code window}: it may be that much later, if that is easier on everybody (episode 12b); zero for on the dot.
 */
public record JobSchedule(Instant at, String cron, String zone, Overlap overlap, Duration window) {

    /** What becomes of a run that is due while the job's last one is still going (episode 3c). */
    public enum Overlap { ALLOW, SKIP }

    public JobSchedule(Instant at, String cron, String zone) {
        this(at, cron, zone, Overlap.ALLOW, Duration.ZERO);
    }

    public boolean recurring() {
        return cron != null;
    }
}
