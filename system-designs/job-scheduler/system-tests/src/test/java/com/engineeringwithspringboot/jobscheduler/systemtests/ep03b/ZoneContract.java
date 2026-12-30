package com.engineeringwithspringboot.jobscheduler.systemtests.ep03b;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node.Service;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Sent;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SimulatedTime;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/** Episode 3b: "every day at ten", in Berlin, around the two nights when the clocks change. */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)           // time only goes forward
abstract class ZoneContract extends SimulatedTime {

    /** schedule.zone */
    abstract String zone();

    @Override
    protected Instant startsAt() {
        return Instant.parse("2026-10-23T12:00:00Z");
    }

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.SCHEDULE, "schedule.zone", zone()).set(Service.SCHEDULE, "schedule.shards", 1);
    }

    /** On 25 October, 03:00 becomes 02:00, and 02:30 comes twice. */
    @Test
    @Order(1)
    void whenTheClocksGoBack() {
        var ten = api.cron("ada", "send-email", "ten", "0 10 * * *", "Europe/Berlin");
        var night = api.cron("ada", "send-email", "night", "30 2 * * *", "Europe/Berlin");
        threeDays();
        assertThat(dues(ten)).as("ten o'clock").isEqualTo(
                times("2026-10-24T08:00:00Z", "2026-10-25T09:00:00Z", "2026-10-26T09:00:00Z"));
        assertThat(dues(night)).as("half past two, once a night").isEqualTo(
                times("2026-10-24T00:30:00Z", "2026-10-25T00:30:00Z", "2026-10-26T01:30:00Z"));
    }

    /** On 28 March, 02:00 becomes 03:00, and there is no 02:30. */
    @Test
    @Order(2)
    void whenTheClocksGoForward() {
        clock.set(Instant.parse("2027-03-26T12:00:00Z"));
        tick();
        var ten = api.cron("bob", "send-email", "ten", "0 10 * * *", "Europe/Berlin");
        var night = api.cron("bob", "send-email", "night", "30 2 * * *", "Europe/Berlin");
        threeDays();
        assertThat(dues(ten)).as("ten o'clock").isEqualTo(
                times("2027-03-27T09:00:00Z", "2027-03-28T08:00:00Z", "2027-03-29T08:00:00Z"));
        assertThat(dues(night)).as("half past two, where there is one").isEqualTo(
                times("2027-03-27T01:30:00Z", "2027-03-29T00:30:00Z"));
    }

    private void threeDays() {
        for (int hour = 0; hour < 72; hour++) {
            clock.advance(Duration.ofHours(1));
            tick();
        }
    }

    private List<Instant> dues(String job) {
        return sent.of(job).stream().map(Sent.Message::due).sorted().toList();
    }

    private static List<Instant> times(String... times) {
        return Stream.of(times).map(Instant::parse).toList();
    }
}
