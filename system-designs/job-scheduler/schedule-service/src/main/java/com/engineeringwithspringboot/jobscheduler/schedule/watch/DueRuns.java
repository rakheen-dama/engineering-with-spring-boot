package com.engineeringwithspringboot.jobscheduler.schedule.watch;

import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleProperties;
import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleProperties.Due;
import com.engineeringwithspringboot.jobscheduler.schedule.jobs.Job;
import com.engineeringwithspringboot.jobscheduler.schedule.jobs.JobStore;
import com.engineeringwithspringboot.jobscheduler.schedule.jobs.Timing;
import com.engineeringwithspringboot.jobscheduler.schedule.runs.Run;
import com.engineeringwithspringboot.jobscheduler.schedule.runs.RunKeys;
import com.engineeringwithspringboot.jobscheduler.schedule.runs.RunStore;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/** Episode 2: which runs a poll finds. */
@Component
class DueRuns {

    private final Due option;
    private final JobStore jobs;
    private final RunStore runs;
    private final RunKeys keys;
    private final Timing timing;

    DueRuns(ScheduleProperties properties, JobStore jobs, RunStore runs, RunKeys keys, Timing timing) {
        this.option = properties.due();
        this.jobs = jobs;
        this.runs = runs;
        this.keys = keys;
        this.timing = timing;
    }

    List<Run> find(int shard, Instant from, Instant to) {
        return option == Due.RUNS ? runs.pending(shard, from, to) : evaluateAll(shard, from, to);
    }

    /** ❌ There are only definitions, so every poll goes through all of them and asks each: is it time? */
    private List<Run> evaluateAll(int shard, Instant from, Instant to) {
        var due = new ArrayList<Run>();
        for (var job : jobs.all()) {
            if (keys.shard(job.jobId()) == shard) {
                timesOf(job, from, to).stream().map(time -> Run.of(job, time, null))
                        .filter(run -> runs.putIfAbsent(run) || runs.isPending(run)).forEach(due::add);
            }
        }
        return due;
    }

    private List<Instant> timesOf(Job job, Instant from, Instant to) {
        if (!job.schedule().recurring()) {
            var at = timing.first(job, job.createdAt());
            return at.isBefore(from) || at.isAfter(to) ? List.of() : List.of(at);
        }
        var times = new ArrayList<Instant>();
        for (var time = timing.next(job, from.minusMillis(1)); time != null && !time.isAfter(to);
                time = timing.next(job, time)) {
            if (!time.isBefore(job.createdAt())) {
                times.add(time);
            }
        }
        return times;
    }
}
