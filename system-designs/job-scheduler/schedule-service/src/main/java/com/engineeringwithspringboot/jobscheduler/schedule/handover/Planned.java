package com.engineeringwithspringboot.jobscheduler.schedule.handover;

import com.engineeringwithspringboot.jobscheduler.schedule.jobs.Job;
import com.engineeringwithspringboot.jobscheduler.schedule.runs.Run;

/** A run about to be sent, with the definition it belongs to. */
public record Planned(Run run, Job job) {
}
