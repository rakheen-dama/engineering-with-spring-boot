package com.engineeringwithspringboot.jobscheduler.schedule.watch;

import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleProperties;
import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleProperties.CatchUp;
import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleProperties.Dispatch;
import com.engineeringwithspringboot.jobscheduler.schedule.aws.Parallel;
import com.engineeringwithspringboot.jobscheduler.schedule.handover.HandOver;
import com.engineeringwithspringboot.jobscheduler.schedule.runs.Run;
import com.engineeringwithspringboot.jobscheduler.schedule.trace.TraceContexts;
import java.time.Instant;
import java.time.InstantSource;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Every few minutes, shard by shard: reads the runs due until a little after the next poll, and hands them over
 * (episode 4). The queue keeps each until its second.
 */
@Component
public class Watcher {

    private static final Logger log = LoggerFactory.getLogger(Watcher.class);
    private static final int SHARDS_AT_ONCE = 8;

    private final Shards shards;
    private final DueRuns dueRuns;
    private final HandOver handOver;
    private final TraceContexts traces;
    private final InstantSource clock;
    private final ScheduleProperties properties;

    Watcher(Shards shards, DueRuns dueRuns, HandOver handOver, TraceContexts traces, InstantSource clock,
            ScheduleProperties properties) {
        this.shards = shards;
        this.dueRuns = dueRuns;
        this.handOver = handOver;
        this.traces = traces;
        this.clock = clock;
        this.properties = properties;
    }

    /** Looks after the leases, and polls the shards whose last poll is long enough ago. */
    public void tick() {
        var now = clock.instant();
        var toPoll = shards.mine().stream()
                .filter(shard -> !shard.polledAt().plus(properties.pollEvery()).isAfter(now)).toList();
        Parallel.map(toPoll, SHARDS_AT_ONCE, shard -> {
            if (shards.keep(shard)) {
                traces.continueTrace(null, "poll", () -> poll(shard));
            }
            return null;
        });
    }

    private void poll(Shards.Shard shard) {
        var now = clock.instant();
        // ❌ poll-and-run: only what is due already. Whatever becomes due before the next poll waits for it.
        var horizon = properties.dispatch() == Dispatch.POLL_AND_RUN ? now : now.plus(properties.lookAhead());
        // ❌ current-hour: after an outage, what was due in the hours before is never read again.
        var from = properties.catchUp() == CatchUp.CURRENT_HOUR ? now.truncatedTo(ChronoUnit.HOURS) : shard.cursor();
        try {
            // Whoever has claimed a run is about to send it: look again when the claim is over.
            var found = dueRuns.find(shard.number(), from, horizon).stream()
                    .collect(Collectors.partitioningBy(run -> run.claimedAt(now)));
            var claimed = found.get(true);
            var refused = handOver.handOver(found.get(false), horizon);
            // Runs that are still to be sent don't wait minutes for the next poll.
            var polledAt = !refused.isEmpty() ? Instant.EPOCH
                    : claimed.isEmpty() ? now : now.minus(properties.pollEvery()).plus(ScheduleProperties.CLAIM);
            // It begins with the earliest of them. Runs created since this poll began are due after it began.
            var cursor = Stream.concat(claimed.stream(), refused.stream()).map(Run::due).min(Comparator.naturalOrder())
                    .filter(now::isAfter).orElse(now).minus(properties.slack());
            shards.polled(shard, polledAt, cursor);
        } catch (RuntimeException e) {
            log.warn("shard {}: this poll broke off, the next tick begins it again: {}", shard.number(), e.toString());
        }
    }
}
