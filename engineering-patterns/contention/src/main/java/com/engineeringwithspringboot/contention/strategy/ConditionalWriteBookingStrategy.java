package com.engineeringwithspringboot.contention.strategy;

import com.engineeringwithspringboot.contention.BookingResult;
import com.engineeringwithspringboot.contention.BookingStrategy;
import com.engineeringwithspringboot.contention.support.BookingSql;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Episode 2: move the check into the write.
 *
 * <pre>
 * UPDATE events SET available_seats = available_seats - 1
 * WHERE id = ? AND available_seats > 0
 * </pre>
 *
 * The check and the decrement are one atomic statement. When two transactions
 * race for the last seat, the second waits for the first's row lock, re-checks
 * {@code available_seats > 0} against the committed row, and matches zero rows.
 *
 * <p>The trap: zero rows changed is <em>not</em> an error. The booking insert
 * must depend on the update count, or the loser still gets a ticket.
 */
@Component("conditional-write")
public class ConditionalWriteBookingStrategy implements BookingStrategy {

    private final JdbcClient jdbc;
    private final BookingSql bookings;

    public ConditionalWriteBookingStrategy(JdbcClient jdbc, BookingSql bookings) {
        this.jdbc = jdbc;
        this.bookings = bookings;
    }

    @Override
    @Transactional
    public BookingResult book(long eventId, String userId) {
        int rowsChanged = jdbc.sql("""
                        update events
                        set available_seats = available_seats - 1
                        where id = :eventId
                          and available_seats > 0
                        """)
                .param("eventId", eventId)
                .update();

        if (rowsChanged == 0) {
            bookings.requireEvent(eventId);   // zero rows: missing event, or sold out
            return BookingResult.soldOut();
        }
        return BookingResult.booked(bookings.insertBooking(eventId, userId));
    }
}
