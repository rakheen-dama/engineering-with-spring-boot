package com.engineeringwithspringboot.contention.seats;

import com.engineeringwithspringboot.contention.BookingResult;
import com.engineeringwithspringboot.contention.support.BookingSql;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Episode 3, fixed: aim the same conditional write at the thing people fight over.
 *
 * <pre>
 * UPDATE seats SET status = 'sold' WHERE id = ? AND status = 'available'
 * </pre>
 *
 * The seat row is the source of truth. The event's counter becomes a cache,
 * updated in the same transaction.
 */
@Component("seat-conditional-write")
public class SeatConditionalWriteStrategy implements SeatBookingStrategy {

    private final SeatedEvents seats;
    private final BookingSql bookings;
    private final JdbcClient jdbc;

    public SeatConditionalWriteStrategy(SeatedEvents seats, BookingSql bookings, JdbcClient jdbc) {
        this.seats = seats;
        this.bookings = bookings;
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public BookingResult book(long eventId, String seatLabel, String userId) {
        long seatId = seats.seatId(eventId, seatLabel);

        int claimed = jdbc.sql("""
                        update seats
                        set status = 'sold', user_id = :userId
                        where id = :seatId
                          and status = 'available'
                        """)
                .param("userId", userId)
                .param("seatId", seatId)
                .update();

        if (claimed == 0) {
            return BookingResult.soldOut();
        }
        bookings.takeFromCounter(eventId, 1);   // keep the cached count in step
        return BookingResult.booked(bookings.insertSeatBooking(eventId, seatId, userId));
    }
}
