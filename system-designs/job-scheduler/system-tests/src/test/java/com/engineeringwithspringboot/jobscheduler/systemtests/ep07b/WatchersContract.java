package com.engineeringwithspringboot.jobscheduler.systemtests.ep07b;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node.Service;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Sent;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SimulatedTime;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Episode 7b: three watchers. Do they get in each other's way, and is one missed when it dies? */
abstract class WatchersContract extends SimulatedTime {

    private static final List<Node> ALL = List.of(Node.SCHEDULE, Node.SCHEDULE_2, Node.SCHEDULE_3);
    private static final int RUNS = 60;

    private final Map<Node, Sent> sentBy = new EnumMap<>(Map.of(Node.SCHEDULE, sent, Node.SCHEDULE_2, new Sent(clock),
            Node.SCHEDULE_3, new Sent(clock)));

    /** schedule.watchers */
    abstract String watchers();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.nodes(ALL.toArray(Node[]::new)).set(Service.SCHEDULE, "schedule.watchers", watchers())
                .set(Service.SCHEDULE, "schedule.shards", 6).set(Service.SCHEDULE, "schedule.dispatch", "look-ahead")
                .bean(Node.SCHEDULE_2, sentBy.get(Node.SCHEDULE_2)).bean(Node.SCHEDULE_3, sentBy.get(Node.SCHEDULE_3));
    }

    /** They find out about each other, and share the shards. Then the first poll is due in five minutes. */
    @BeforeEach
    void settle() {
        for (int i = 0; i < 3; i++) {
            clock.advance(TICK);
            ALL.forEach(this::tick);
        }
    }

    @Test
    void eachRunIsSentOnce() {
        var jobs = IntStream.range(0, RUNS).mapToObj(i ->
                api.at("ada", "send-email", "job", clock.instant().plus(Duration.ofMinutes(9)))).toList();
        // The worst moment: each has read what is due, and none has marked any of it.
        var allHaveRead = new CountDownLatch(ALL.size());
        sentBy.values().forEach(s -> s.beforeSending(once(() -> arrive(allHaveRead))));
        for (var end = clock.instant().plus(Duration.ofMinutes(6)); clock.instant().isBefore(end); ) {
            clock.advance(TICK);
            try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
                ALL.forEach(watcher -> threads.submit(() -> tick(watcher)));
            }
        }

        long messages = messages().stream().filter(m -> jobs.contains(m.jobId())).count();
        System.out.printf("episode 7b, %s: %d messages for %d runs%n", watchers(), messages, RUNS);
        assertThat(jobs).as("sent").allSatisfy(job ->
                assertThat(messages()).anyMatch(m -> m.jobId().equals(job)));
        assertThat(messages).as("messages").isEqualTo(RUNS);
        assertThat(sentBy.values()).as("each watcher does its share").allSatisfy(s ->
                assertThat(s.messages()).anyMatch(m -> jobs.contains(m.jobId())));
    }

    @Test
    void nothingIsLateWhenOneDies() {
        var start = clock.instant();
        var jobs = new ArrayList<String>();
        for (int seconds = 320; seconds <= 900; seconds += 10) {
            jobs.add(api.at("bob", "send-email", "job", start.plusSeconds(seconds)));
        }
        while (clock.instant().isBefore(start.plusSeconds(900))) {
            clock.advance(TICK);
            // The first one is gone right before its poll, with a third of the shards still in its name.
            boolean firstIsAlive = clock.instant().isBefore(start.plusSeconds(280));
            ALL.stream().filter(watcher -> firstIsAlive || watcher != Node.SCHEDULE).forEach(this::tick);
        }
        assertThat(jobs).allSatisfy(job -> assertThat(messages()).as("in time").anySatisfy(m -> {
            assertThat(m.jobId()).isEqualTo(job);
            assertThat(m.late()).isBetween(Duration.ZERO, Duration.ofSeconds(2));
        }));
    }

    private List<Sent.Message> messages() {
        return sentBy.values().stream().flatMap(s -> s.messages().stream()).toList();
    }

    private static Runnable once(Runnable action) {
        var done = new AtomicBoolean();
        return () -> {
            if (done.compareAndSet(false, true)) {
                action.run();
            }
        };
    }

    private static void arrive(CountDownLatch latch) {
        latch.countDown();
        try {
            latch.await(3, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
