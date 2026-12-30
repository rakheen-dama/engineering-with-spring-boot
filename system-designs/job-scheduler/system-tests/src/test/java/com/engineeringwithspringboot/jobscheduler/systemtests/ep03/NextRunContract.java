package com.engineeringwithspringboot.jobscheduler.systemtests.ep03;

import com.engineeringwithspringboot.jobscheduler.systemtests.support.Deaths;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Gate;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node.Service;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SimulatedTime;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.jobscheduler.outside.World;
import com.engineeringwithspringboot.jobscheduler.worker.run.RunMessage;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

/** Episode 3: a job for every minute, and a run that doesn't end as it should. Is there a next one? */
abstract class NextRunContract extends SimulatedTime {

    private final Deaths workers = new Deaths();

    /** schedule.next-run */
    abstract String nextRun();

    /** Half past the minute, so that the first run is due in 30 s. A poll every minute that hardly looks ahead. */
    @Override
    protected Instant startsAt() {
        return EIGHT.plusSeconds(30);
    }

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.nodes(Node.OUTSIDE, Node.WORKER, Node.SCHEDULE).bean(Service.WORKER, workers)
                .set(Service.SCHEDULE, "schedule.next-run", nextRun()).set(Service.SCHEDULE, "schedule.poll-every", "10s")
                .set(Service.SCHEDULE, "schedule.look-ahead", "1s")
                .set(Service.SCHEDULE, "schedule.attempts", 1).set(Service.WORKER, "worker.backoff", "");
    }

    @Test
    void aSlowRunDoesNotHoldUpTheNextOnes() {
        var gate = new Gate();
        var held = new AtomicBoolean();
        workers.beforeCalling((run, attempt) -> {
            if (run.userId().equals("ada") && held.compareAndSet(false, true)) {
                gate.pass();
            }
        });
        var job = api.cron("ada", "send-email", "slow", "* * * * *", "UTC");
        try {
            var first = nextMinute();
            gate.awaitArrival();                                        // and there it stays, for longer than a minute
            nextMinute();
            nextMinute();
            eventually("runs started", () -> startedBy(job),
                    List.of(first, first.plusSeconds(60), first.plusSeconds(120)));
        } finally {
            gate.open();
        }
    }

    @Test
    void aFailedRunIsNotTheEndOfTheJob() {
        world().rule("pay-out", new World.Rule(500, Duration.ZERO));
        var job = api.cron("bob", "pay-out", "failing", "* * * * *", "UTC");
        var first = nextMinute();
        eventually("the first run", () -> api.runs("bob").getLast().status(), "FAILED");
        nextMinute();
        eventually("runs started", () -> startedBy(job), List.of(first, first.plusSeconds(60)));
    }

    private List<Instant> startedBy(String job) {
        return workers.started().stream().filter(run -> run.jobId().equals(job)).map(RunMessage::due).sorted().toList();
    }

    /** Moves the clock to the next full minute, and has the watcher look. */
    private Instant nextMinute() {
        var minute = Instant.ofEpochSecond((clock.instant().getEpochSecond() / 60 + 1) * 60);
        clock.set(minute);
        tick();
        return minute;
    }
}
