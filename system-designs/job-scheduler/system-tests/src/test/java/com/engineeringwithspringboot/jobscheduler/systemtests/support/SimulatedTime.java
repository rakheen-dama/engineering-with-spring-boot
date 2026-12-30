package com.engineeringwithspringboot.jobscheduler.systemtests.support;

import com.engineeringwithspringboot.jobscheduler.schedule.aws.DynamoMeter;
import com.engineeringwithspringboot.jobscheduler.schedule.watch.Watcher;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node.Service;
import java.time.Duration;
import java.time.Instant;

/**
 * Minutes and hours in seconds: schedule-service gets a clock that only the test moves, and its watcher ticks when the
 * test says so. When a run starts is worked out from the message ({@link Sent}); there are no workers unless a contract
 * asks for them. Polls are five minutes apart and look six minutes ahead, as in production.
 */
public abstract class SimulatedTime extends SystemTest {

    protected static final Instant EIGHT = Instant.parse("2026-12-30T08:00:00Z");
    /** As often as the real watcher ticks. */
    protected static final Duration TICK = Duration.ofSeconds(5);

    protected final TestClock clock = new TestClock(EIGHT);
    protected final Sent sent = new Sent(clock);

    protected Instant startsAt() {
        return EIGHT;
    }

    @Override
    void prepare(SystemUnderTest.Builder system) {
        clock.set(startsAt());
        system.nodes(Node.SCHEDULE).bean(Service.SCHEDULE, clock).bean(Service.WORKER, clock).bean(Node.SCHEDULE, sent)
                .set(Service.SCHEDULE, "schedule.tick-every", "0s");
    }

    protected void tick() {
        tick(Node.SCHEDULE);
    }

    protected void tick(Node watcher) {
        system.bean(watcher, Watcher.class).tick();
    }

    /** Lets time pass, tick by tick. */
    protected void pass(Duration time) {
        for (var end = clock.instant().plus(time); clock.instant().isBefore(end); ) {
            clock.advance(TICK);
            tick();
        }
    }

    protected DynamoMeter meter() {
        return system.bean(Node.SCHEDULE, DynamoMeter.class);
    }
}
