package com.engineeringwithspringboot.contention;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.MeterRegistry;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The count contract: the rules every counter-based booking strategy must satisfy.
 *
 * <p>To test a new strategy, subclass this and return its bean name from
 * {@link #strategy()}. If the strategy is wrong on purpose, tag the subclass
 * {@code @Tag("known-broken")}.
 */
@ContentionIntegrationTest
abstract class BookingStrategyContractTest {

    static final int CAPACITY = 100;
    static final int CONCURRENT_BUYERS = 1_000;

    @Autowired
    BookingService bookingService;

    @Autowired
    EventRepository events;

    @Autowired
    BookingRepository bookings;

    @Autowired
    MeterRegistry meters;

    /** Bean name of the strategy under test, e.g. {@code "naive"}. */
    protected abstract String strategy();

    @Test
    void sellsExactlyOneSeatToASingleBuyer() {
        var event = events.save(new Event("single buyer", CAPACITY));

        var result = bookingService.book(strategy(), event.getId(), "alice");

        assertThat(result).isInstanceOf(BookingResult.Booked.class);
        assertThat(bookings.countByEventId(event.getId())).isEqualTo(1);
        assertThat(events.findById(event.getId()).orElseThrow().getAvailableSeats())
                .isEqualTo(CAPACITY - 1);
    }

    @Test
    void reportsSoldOutOnceCapacityIsReached() {
        var event = events.save(new Event("tiny venue", 1));

        var first = bookingService.book(strategy(), event.getId(), "alice");
        var second = bookingService.book(strategy(), event.getId(), "bob");

        assertThat(first).isInstanceOf(BookingResult.Booked.class);
        assertThat(second).isInstanceOf(BookingResult.SoldOut.class);
    }

    /**
     * The test that matters: many buyers, few seats, all at the same instant.
     * Then check the database - not the return values - for the truth.
     */
    @Test
    void neverOversellsUnderConcurrentLoad() throws Exception {
        long eventId = events.save(new Event("hot concert", CAPACITY)).getId();

        var retriesBefore = Retries.byReason(meters, strategy());
        var outcomes = Race.run(CONCURRENT_BUYERS, i -> bookingService.book(strategy(), eventId, "user-" + i));

        long sold = bookings.countByEventId(eventId);
        int available = events.findById(eventId).orElseThrow().getAvailableSeats();
        long reportedBooked = Race.values(outcomes).stream().filter(r -> r instanceof BookingResult.Booked).count();
        long failures = Race.failures(outcomes);

        System.out.printf("[%s] capacity=%d sold=%d availableSeats=%d reportedBooked=%d failures=%d%n",
                strategy(), CAPACITY, sold, available, reportedBooked, failures);
        var retried = Retries.since(retriesBefore, Retries.byReason(meters, strategy()));
        if (!retried.isEmpty()) {
            System.out.printf("[%s] retries: %s%n", strategy(), retried);
        }

        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(sold)
                    .as("bookings must never exceed capacity (overselling)")
                    .isLessThanOrEqualTo(CAPACITY);
            softly.assertThat(sold + available)
                    .as("every seat must be accounted for: sold + available == capacity (lost updates)")
                    .isEqualTo(CAPACITY);
            softly.assertThat(sold)
                    .as("with more buyers than seats, every seat should sell (underselling)")
                    .isEqualTo(CAPACITY);
            softly.assertThat(reportedBooked)
                    .as("what we told users must match what the database recorded")
                    .isEqualTo(sold);
        });
    }
}
