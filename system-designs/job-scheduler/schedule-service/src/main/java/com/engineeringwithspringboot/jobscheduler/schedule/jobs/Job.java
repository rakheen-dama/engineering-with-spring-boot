package com.engineeringwithspringboot.jobscheduler.schedule.jobs;

import java.time.Instant;

/** A definition: what to do ({@code task}), with what ({@code parameters}, JSON), when, and for whom. It never runs. */
public record Job(String jobId, String userId, String task, String parameters, JobSchedule schedule, Instant createdAt) {
}
