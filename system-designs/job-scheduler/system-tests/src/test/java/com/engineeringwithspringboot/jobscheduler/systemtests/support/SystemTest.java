package com.engineeringwithspringboot.jobscheduler.systemtests.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node.Service;
import com.engineeringwithspringboot.jobscheduler.outside.World;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;

/**
 * One system per test class: {@link #configure} chooses the options, and the tests use it as its users do. Time is real
 * here, with polls every second instead of every five minutes; {@link SimulatedTime} is for the contracts about minutes
 * and hours.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public abstract class SystemTest {

    protected SystemUnderTest system;
    protected Api api;

    /** The episode's options. */
    protected void configure(SystemUnderTest.Builder system) {
    }

    /** What every system of this kind has; {@link #configure} comes after it. */
    void prepare(SystemUnderTest.Builder system) {
        system.set(Service.SCHEDULE, "schedule.tick-every", "200ms").set(Service.SCHEDULE, "schedule.poll-every", "1s")
                .set(Service.SCHEDULE, "schedule.look-ahead", "10s");
    }

    @BeforeAll
    void startSystem() {
        var builder = SystemUnderTest.builder();
        prepare(builder);
        configure(builder);
        system = builder.start();
        api = new Api(system.entry());
    }

    @AfterAll
    void stopSystem() {
        if (system != null) {
            system.close();
        }
    }

    protected World world() {
        return system.bean(Node.OUTSIDE, World.class);
    }

    /** The calls that carried this note, in the order they arrived. */
    protected List<World.Call> calls(String note) {
        return world().calls().stream().filter(call -> call.parameters().contains('"' + note + '"')).toList();
    }

    protected static <T> void atOnce(List<T> inputs, Consumer<T> work) {
        try (var threads = Executors.newFixedThreadPool(16)) {
            var running = inputs.stream().map(input -> threads.submit(() -> work.accept(input))).toList();
            for (var task : running) {
                try {
                    task.get();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }
        }
    }

    protected static void sleep(Duration time) {
        try {
            Thread.sleep(time);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Waits (a little) until {@code actual} equals {@code expected}; the last value seen is in the message. */
    protected static <T> void eventually(String what, Supplier<T> actual, T expected) {
        within(Duration.ofSeconds(15), what, actual, expected);
    }

    protected static <T> void within(Duration limit, String what, Supplier<T> actual, T expected) {
        await().alias(what).atMost(limit).pollInterval(Duration.ofMillis(100)).ignoreExceptions()
                .untilAsserted(() -> assertThat(actual.get()).as(what).isEqualTo(expected));
    }
}
