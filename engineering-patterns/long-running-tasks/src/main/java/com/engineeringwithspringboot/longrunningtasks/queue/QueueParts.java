package com.engineeringwithspringboot.longrunningtasks.queue;

import com.engineeringwithspringboot.longrunningtasks.LongTasksProperties;
import com.engineeringwithspringboot.longrunningtasks.demo.FailureInjector;
import com.engineeringwithspringboot.longrunningtasks.export.JobStore;
import org.springframework.stereotype.Component;

/** What every queued strategy is built from, in one bean, so each strategy's constructor stays one line. */
@Component
public record QueueParts(JobStore jobs, JobQueue queue, FailureInjector failures, LongTasksProperties properties) {
}
