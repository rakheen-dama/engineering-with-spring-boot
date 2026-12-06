package com.engineeringwithspringboot.contention.seats;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.contention.BookingResult;
import com.engineeringwithspringboot.contention.ContentionIntegrationTest;
import com.engineeringwithspringboot.contention.Race;
import java.util.Map;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The seat contract (episode 3): no specific seat is ever sold twice.
 *
 * <p>Needed because the count contract can't see this bug: the counter stays
 * perfectly accurate while two people own seat A15.
 */
@ContentionIntegrationTest
abstract class SeatBookingContractTest {

    @Autowired
    Map<String, SeatBookingStrategy> strategies;

    @Autowired
    SeatedEvents seatedEvents;

    @Autowired
    JdbcClient jdbc;

    protected abstract String strategy();

    private SeatBookingStrategy subject() {
        return strategies.get(strategy());
    }

    @Test
    void manyBuyersSameSeatExactlyOneWins() throws Exception {
        long eventId = seatedEvents.create("front row", 10, 10).getId();
        long seatId = seatedEvents.seatId(eventId, "A5");

        var outcomes = Race.run(500, i -> subject().book(eventId, "A5", "user-" + i));

        long winners = Race.values(outcomes).stream().filter(r -> r instanceof BookingResult.Booked).count();
        long bookingsForSeat = jdbc.sql("select count(*) from bookings where seat_id = :seatId")
                .param("seatId", seatId).query(Long.class).single();
        System.out.printf("[%s] seat A5: winners=%d bookingsForSeat=%d failures=%d%n",
                strategy(), winners, bookingsForSeat, Race.failures(outcomes));

        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(bookingsForSeat).as("seat A5 sold to more than one person").isEqualTo(1);
            softly.assertThat(winners).as("buyers told they got A5").isEqualTo(1);
        });
    }

    @Test
    void everySeatSellsExactlyOnceWhenBuyersSpreadOut() throws Exception {
        long eventId = seatedEvents.create("whole venue", 10, 10).getId();
        var labels = seatedEvents.seats(eventId).stream().map(SeatRef::label).toList();

        var outcomes = Race.run(1_000, i -> subject().book(eventId, labels.get(i % labels.size()), "user-" + i));

        long doubleSoldSeats = jdbc.sql("""
                        select count(*) from (
                          select seat_id from bookings where event_id = :eventId
                          group by seat_id having count(*) > 1
                        ) as doubles
                        """)
                .param("eventId", eventId).query(Long.class).single();
        long soldSeats = jdbc.sql("select count(*) from seats where event_id = :eventId and status = 'sold'")
                .param("eventId", eventId).query(Long.class).single();

        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(doubleSoldSeats).as("seats sold more than once").isZero();
            softly.assertThat(soldSeats).as("every seat should sell").isEqualTo(100);
            softly.assertThat(Race.failures(outcomes)).as("unexpected errors").isZero();
        });
    }

    @Test
    void takenSeatReportsSoldOut() {
        long eventId = seatedEvents.create("small", 1, 2).getId();

        assertThat(subject().book(eventId, "A1", "alice")).isInstanceOf(BookingResult.Booked.class);
        assertThat(subject().book(eventId, "A2", "bob")).isInstanceOf(BookingResult.Booked.class);
        assertThat(subject().book(eventId, "A1", "carol")).isInstanceOf(BookingResult.SoldOut.class);
    }
}
