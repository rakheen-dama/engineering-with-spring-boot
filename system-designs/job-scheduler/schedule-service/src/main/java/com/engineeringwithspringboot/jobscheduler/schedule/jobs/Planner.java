package com.engineeringwithspringboot.jobscheduler.schedule.jobs;

import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleProperties;
import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleProperties.Dispatch;
import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleProperties.Due;
import com.engineeringwithspringboot.jobscheduler.schedule.handover.HandOver;
import com.engineeringwithspringboot.jobscheduler.schedule.handover.Planned;
import com.engineeringwithspringboot.jobscheduler.schedule.runs.Run;
import com.engineeringwithspringboot.jobscheduler.schedule.runs.RunStore;
import com.engineeringwithspringboot.jobscheduler.schedule.trace.TraceContexts;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Writes down a run that is new, and hands it over itself if it is due before the watcher would see it (episode 4). */
@Component
public class Planner {

    private static final Logger log = LoggerFactory.getLogger(Planner.class);

    private final JobStore jobs;
    private final RunStore runs;
    private final Timing timing;
    private final HandOver handOver;
    private final TraceContexts traces;
    private final InstantSource clock;
    private final ScheduleProperties properties;

    Planner(JobStore jobs, RunStore runs, Timing timing, HandOver handOver, TraceContexts traces, InstantSource clock,
            ScheduleProperties properties) {
        this.jobs = jobs;
        this.runs = runs;
        this.timing = timing;
        this.handOver = handOver;
        this.traces = traces;
        this.clock = clock;
        this.properties = properties;
    }

    /** A new job, with its first run. */
    public void created(Job job) {
        if (properties.due() == Due.EVALUATE_ALL) {
            jobs.create(job);
            return;
        }
        var due = timing.first(job, clock.instant());
        var first = Run.of(job, due, traces.current());
        if (soon(first)) {
            jobs.create(job, first.claimed(claim()));
            handOverNow(new Planned(first, job));
        } else {
            jobs.create(job, first);
        }
    }

    /** ❌ Episode 3: a recurring job's next run, after the last one has completed. */
    public void completed(Job job) {
        var due = timing.next(job, clock.instant());
        if (due != null) {
            var next = Run.of(job, due, null);
            if (soon(next)) {
                runs.putIfAbsent(next.claimed(claim()));
                handOverNow(new Planned(next, job));
            } else {
                runs.putIfAbsent(next);
            }
        }
    }

    /** Due within the look-ahead, it may lie behind the watcher's last poll, and its next one can be minutes away. */
    private boolean soon(Run run) {
        return properties.dispatch() == Dispatch.LOOK_AHEAD_AND_DIRECT && !run.due().isAfter(horizon());
    }

    /** If this fails the run is still written down, and once the claim is over a poll finds it: late, not lost. */
    private void handOverNow(Planned planned) {
        try {
            handOver.handOverPlanned(List.of(planned), horizon());
        } catch (RuntimeException e) {
            log.warn("run {} could not be handed over at once, the watcher will: {}", planned.run().id(), e.toString());
        }
    }

    private Instant horizon() {
        return clock.instant().plus(properties.lookAhead());
    }

    private Instant claim() {
        return clock.instant().plus(ScheduleProperties.CLAIM);
    }
}
