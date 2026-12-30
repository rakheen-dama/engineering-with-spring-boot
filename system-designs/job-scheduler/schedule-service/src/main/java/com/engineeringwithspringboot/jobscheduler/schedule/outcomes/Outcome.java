package com.engineeringwithspringboot.jobscheduler.schedule.outcomes;

import com.engineeringwithspringboot.jobscheduler.schedule.runs.RunStatus;

/** What a worker reports (contracts/events/outcome.schema.json). {@code attempt} counts from 1. */
record Outcome(String runId, RunStatus status, int attempt, String error) {
}
