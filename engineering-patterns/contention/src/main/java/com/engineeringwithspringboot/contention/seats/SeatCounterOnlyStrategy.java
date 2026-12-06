package com.engineeringwithspringboot.contention.seats;

import com.engineeringwithspringboot.contention.BookingResult;
import com.engineeringwithspringboot.contention.support.BookingSql;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Episode 3, broken on purpose: guards the <em>counter</em>, not the seat.
 *
 * <p>The decrement is the safe episode-2 conditional write, so the count is
 * always correct. But with 100 seats left, 100 people can all "buy" seat A15:
 * nothing ever asked the database whether A15 itself was free.
 */
@Component("seat-counter-only")
public class SeatCounterOnlyStrategy implements SeatBookingStrategy {

    private final SeatedEvents seats;
    private final BookingSql bookings;
    private final JdbcClient jdbc;

    public SeatCounterOnlyStrategy(SeatedEvents seats, BookingSql bookings, JdbcClient jdbc) {
        this.seats = seats;
        this.bookings = bookings;
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public BookingResult book(long eventId, String seatLabel, String userId) {
        long seatId = seats.seatId(eventId, seatLabel);

        if (!bookings.takeFromCounter(eventId, 1)) {           // guards "a seat is left"...
            return BookingResult.soldOut();
        }
        jdbc.sql("update seats set status = 'sold', user_id = :userId where id = :seatId")  // ...not "A15 is left"
                .param("userId", userId)
                .param("seatId", seatId)
                .update();
        return BookingResult.booked(bookings.insertSeatBooking(eventId, seatId, userId));
    }
}
