package com.engineeringwithspringboot.topk.systemtests.support;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;

import static org.awaitility.Awaitility.await;

/**
 * One system per test class: {@link #configure} chooses the options; the tests act as players (sending views through
 * the gateway) and readers (asking for top K through the gateway), and compare what the system answers with the
 * {@link Truth} of everything they sent. Every service runs on the class's {@link TestClock}.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public abstract class SystemTest {

    protected SystemUnderTest system;
    protected Api api;
    protected Counter counter;
    protected final Truth truth = new Truth();
    protected TestClock clock;

    /** Where the class's clock starts. */
    protected Instant start() {
        return Instant.parse("2026-12-01T00:30:00Z");
    }

    /** The episode's options. */
    protected void configure(SystemUnderTest.Builder system) {
    }

    @BeforeAll
    void startSystem() {
        clock = new TestClock(start());
        var builder = SystemUnderTest.builder()
                .bean(Service.COUNTER, clock).bean(Service.TOPK, clock).bean(Service.INGEST, clock);
        configure(builder);
        system = builder.start();
        api = new Api(system.uri(Service.GATEWAY), system.countsRequestsOnce());
        counter = new Counter(system);
    }

    @AfterAll
    void stopSystem() {
        if (system != null) {
            system.close();
        }
    }

    /** {@code n} views of one video at one moment, each by a different viewer. */
    protected static List<View> views(String videoId, int n, Instant at) {
        var views = new ArrayList<View>(n);
        for (int i = 0; i < n; i++) {
            views.add(new View(videoId, "u-" + UUID.randomUUID(), at));
        }
        return views;
    }

    /** Sends views through the gateway and records them in the truth. */
    protected void send(List<View> views) {
        api.send(views);
        truth.add(views);
    }

    /**
     * Waits (a little) until {@code actual} equals {@code expected}; returns the last value seen. A read that fails
     * meanwhile (a 503 before the first snapshot) counts as "not yet"; the last failure is reported at the timeout.
     */
    protected static <T> T eventually(Supplier<T> actual, T expected, Duration within) {
        return await().alias("expected " + expected).atMost(within).pollInterval(Duration.ofMillis(100))
                .ignoreExceptions().until(actual::get, expected::equals);
    }
}
