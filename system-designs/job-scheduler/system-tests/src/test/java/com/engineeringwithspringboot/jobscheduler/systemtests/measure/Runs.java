package com.engineeringwithspringboot.jobscheduler.systemtests.measure;

import com.engineeringwithspringboot.jobscheduler.schedule.jobs.Job;
import com.engineeringwithspringboot.jobscheduler.schedule.jobs.JobSchedule;
import com.engineeringwithspringboot.jobscheduler.schedule.jobs.Planner;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.function.IntFunction;

/** Many one-off jobs, created without the web layer. */
final class Runs {

    private Runs() {
    }

    static void create(SystemUnderTest system, int n, Instant now, IntFunction<Instant> due) {
        var planner = system.bean(Node.SCHEDULE, Planner.class);
        try (var threads = Executors.newFixedThreadPool(16)) {
            for (int i = 0; i < n; i++) {
                var job = new Job(UUID.randomUUID().toString(), "ada", "send-email", "{\"to\":\"ada@example.com\"}",
                        new JobSchedule(due.apply(i), null, null), now);
                threads.submit(() -> planner.created(job));
            }
        }
    }
}
