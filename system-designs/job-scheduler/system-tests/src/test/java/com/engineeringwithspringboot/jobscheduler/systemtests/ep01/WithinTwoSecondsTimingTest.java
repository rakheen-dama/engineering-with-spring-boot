package com.engineeringwithspringboot.jobscheduler.systemtests.ep01;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemTest;
import java.time.Duration;
import java.time.Instant;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The requirement itself, on a real clock: every run starts within two seconds of its time, and none before it. */
@Tag("timing")
class WithinTwoSecondsTimingTest extends SystemTest {

    private static final int JOBS = 60;

    @Test
    void everyRunStartsInTime() {
        var start = Instant.now();
        atOnce(IntStream.range(0, JOBS).boxed().toList(),
                i -> api.at("ada", "send-email", "in time", start.plusMillis(2_000 + i * 100)));
        within(Duration.ofSeconds(20), "calls", () -> calls("in time").size(), JOBS);
        var late = calls("in time").stream().map(call -> call.late().toMillis()).sorted().toList();
        System.out.printf("episode 1: %d runs, late by %d ms at least, %d ms in the middle, %d ms at most%n", JOBS,
                late.getFirst(), late.get(JOBS / 2), late.getLast());
        assertThat(late.getFirst()).as("the earliest").isNotNegative();
        assertThat(late.getLast()).as("the latest").isLessThanOrEqualTo(2_000);
    }
}
