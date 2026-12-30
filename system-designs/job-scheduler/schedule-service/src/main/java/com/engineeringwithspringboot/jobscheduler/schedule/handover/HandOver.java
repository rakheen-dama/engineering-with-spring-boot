package com.engineeringwithspringboot.jobscheduler.schedule.handover;

import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleProperties;
import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleProperties.NextRun;
import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleProperties.OverlapCheck;
import com.engineeringwithspringboot.jobscheduler.schedule.aws.Parallel;
import com.engineeringwithspringboot.jobscheduler.schedule.jobs.JobSchedule.Overlap;
import com.engineeringwithspringboot.jobscheduler.schedule.jobs.JobStore;
import com.engineeringwithspringboot.jobscheduler.schedule.jobs.Timing;
import com.engineeringwithspringboot.jobscheduler.schedule.runs.Run;
import com.engineeringwithspringboot.jobscheduler.schedule.runs.RunStatus;
import com.engineeringwithspringboot.jobscheduler.schedule.runs.RunStore;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Hands runs over to the workers, and writes down the next run of every recurring job among them (episode 3). A
 * recurring job always has exactly one run beyond the horizon, waiting to be found by a later poll.
 */
@Component
public class HandOver {

    private static final int BATCHES_AT_ONCE = 8;

    private final JobStore jobs;
    private final RunStore runs;
    private final Timing timing;
    private final Sender sender;
    private final RunQueues queues;
    private final InstantSource clock;
    private final boolean writesNextRuns;
    private final boolean checksOverlap;

    HandOver(JobStore jobs, RunStore runs, Timing timing, Sender sender, RunQueues queues, InstantSource clock,
             ScheduleProperties properties) {
        this.jobs = jobs;
        this.runs = runs;
        this.timing = timing;
        this.sender = sender;
        this.queues = queues;
        this.clock = clock;
        this.writesNextRuns = properties.nextRun() == NextRun.ON_HAND_OVER;
        this.checksOverlap = properties.overlap() == OverlapCheck.AT_HAND_OVER;
    }

    /**
     * {@code due}: runs up to {@code horizon} that are written down and PENDING. Everything here can be done again: if
     * it breaks off anywhere, the runs not marked yet are found by the next poll. Returns the runs SQS didn't take.
     */
    public List<Run> handOver(List<Run> due, Instant horizon) {
        var definitions = jobs.find(due.stream().map(Run::jobId).collect(Collectors.toSet()));
        return handOverPlanned(due.stream().map(run -> new Planned(run, definitions.get(run.jobId()))).toList(), horizon);
    }

    public List<Run> handOverPlanned(List<Planned> due, Instant horizon) {
        var toSend = new LinkedHashMap<String, Planned>();            // several missed runs lead to the same latest one
        for (var planned : due) {
            if (writesNextRuns && planned.job().schedule().recurring()) {
                withNextRuns(planned, horizon, toSend);
            } else {
                toSend.put(planned.run().id(), planned);
            }
        }
        if (checksOverlap) {
            toSend.values().removeIf(this::skipIfRunning);
        }
        return send(List.copyOf(toSend.values()));
    }

    /** ❌ Episode 3c: is the last run still going? But this one is due in minutes, and the last one may not have begun. */
    private boolean skipIfRunning(Planned planned) {
        if (planned.job().schedule().overlap() == Overlap.ALLOW || !runs.anyRunning(planned.job())) {
            return false;
        }
        runs.mark(planned.run(), RunStatus.SKIPPED);
        return true;
    }

    /** The run, and those after it that are due before the horizon as well. The first one beyond it is only written. */
    private void withNextRuns(Planned planned, Instant horizon, Map<String, Planned> toSend) {
        var latest = skipMissed(planned);
        while (latest != null) {
            toSend.put(latest.run().id(), latest);
            var next = after(latest);
            if (next == null) {
                return;
            }
            boolean soon = !next.run().due().isAfter(horizon);
            var run = soon ? next.run().claimed(clock.instant().plus(ScheduleProperties.CLAIM)) : next.run();
            // Already there: written before a crash, and then a poll finds it by itself.
            latest = runs.putIfAbsent(run) && soon ? next : null;
        }
    }

    /**
     * Episode 6. If later runs of the job are due by now, nobody was watching when this one was. The latest of them is
     * enough: three hours of "every minute" are one run, not 180. Kubernetes and Airflow (by default) do the same.
     */
    private Planned skipMissed(Planned planned) {
        var now = clock.instant();
        var latest = planned;
        for (var next = after(planned); next != null && !next.run().due().isAfter(now); next = after(next)) {
            latest = next;
        }
        if (latest == planned) {
            return planned;
        }
        // Somebody may have written it and died, or lost the shard to this watcher: it still has to be sent.
        boolean open = runs.putIfAbsent(latest.run()) || runs.isPending(latest.run());
        runs.mark(planned.run(), RunStatus.MISSED);          // only now: until the later run is there, this one leads to it
        return open ? latest : null;
    }

    private Planned after(Planned planned) {
        var due = timing.next(planned.job(), planned.run().due());
        return due == null ? null : new Planned(Run.of(planned.job(), due, null), planned.job());
    }

    private List<Run> send(List<Planned> toSend) {
        record Batch(String queue, List<Planned> runs) {
        }
        var batches = new ArrayList<Batch>();
        toSend.stream().collect(Collectors.groupingBy(p -> queues.queueOf(p.run().task()))).forEach((queue, all) -> {
            for (int i = 0; i < all.size(); i += RunQueues.BATCH) {
                batches.add(new Batch(queue, all.subList(i, Math.min(i + RunQueues.BATCH, all.size()))));
            }
        });
        return Parallel.map(batches, BATCHES_AT_ONCE, batch -> sender.send(batch.queue(), batch.runs())).stream()
                .flatMap(List::stream).map(Planned::run).toList();
    }
}
