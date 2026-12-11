package com.engineeringwithspringboot.contention.limits;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.contention.BookingRepository;
import com.engineeringwithspringboot.contention.BookingResult;
import com.engineeringwithspringboot.contention.BookingService;
import com.engineeringwithspringboot.contention.ContentionIntegrationTest;
import com.engineeringwithspringboot.contention.Event;
import com.engineeringwithspringboot.contention.EventRepository;
import com.engineeringwithspringboot.contention.Race;
import com.engineeringwithspringboot.contention.Retries;
import io.micrometer.core.instrument.MeterRegistry;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 6 contract: one customer never ends up with more than
 * {@link TicketLimit#MAX_TICKETS_PER_CUSTOMER} tickets, however many tabs they open.
 */
@ContentionIntegrationTest
abstract class TicketLimitContractTest {

    @Autowired
    BookingService bookingService;

    @Autowired
    MeterRegistry meters;

    @Autowired
    EventRepository events;

    @Autowired
    BookingRepository bookings;

    protected abstract String strategy();

    @Test
    void oneCustomerManyTabsStillGetsAtMostFour() throws Exception {
        long eventId = events.save(new Event("limited", 1_000)).getId();

        var retriesBefore = Retries.byReason(meters, strategy());
        var outcomes = Race.run(50, i -> bookingService.book(strategy(), eventId, "greedy"));

        long owned = bookings.countByEventIdAndUserId(eventId, "greedy");
        int available = events.findById(eventId).orElseThrow().getAvailableSeats();
        System.out.printf("[%s] greedy owns=%d availableSeats=%d failures=%d%n",
                strategy(), owned, available, Race.failures(outcomes));
        var retried = Retries.since(retriesBefore, Retries.byReason(meters, strategy()));
        if (!retried.isEmpty()) {
            System.out.printf("[%s] retries: %s%n", strategy(), retried);
        }

        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(owned).as("tickets owned by one customer").isEqualTo(TicketLimit.MAX_TICKETS_PER_CUSTOMER);
            softly.assertThat(owned + available).as("seat counter agrees with bookings").isEqualTo(1_000);
            softly.assertThat(Race.failures(outcomes)).as("unexpected errors").isZero();
        });
    }

    @Test
    void differentCustomersHaveSeparateLimits() {
        long eventId = events.save(new Event("limited", 100)).getId();
        for (int i = 0; i < TicketLimit.MAX_TICKETS_PER_CUSTOMER; i++) {
            assertThat(bookingService.book(strategy(), eventId, "alice")).isInstanceOf(BookingResult.Booked.class);
        }
        assertThat(bookingService.book(strategy(), eventId, "alice")).isInstanceOf(BookingResult.LimitReached.class);
        assertThat(bookingService.book(strategy(), eventId, "bob")).isInstanceOf(BookingResult.Booked.class);
    }
}
