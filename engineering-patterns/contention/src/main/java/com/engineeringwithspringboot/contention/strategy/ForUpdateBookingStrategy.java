package com.engineeringwithspringboot.contention.strategy;

import com.engineeringwithspringboot.contention.BookingResult;
import com.engineeringwithspringboot.contention.BookingStrategy;
import com.engineeringwithspringboot.contention.EventNotFoundException;
import com.engineeringwithspringboot.contention.support.BookingSql;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Episode 5, the pessimistic side of the comparison with {@code optimistic}.
 *
 * <p>The same read-decide-write as the naive strategy, but the read takes the row lock:
 *
 * <pre>
 * SELECT available_seats FROM events WHERE id = ? FOR UPDATE
 * </pre>
 *
 * A second booking for the event waits at its SELECT until the first commits, then reads the
 * committed count. Nobody can decide from a stale number, so the Java-computed write is safe.
 *
 * <p>For a plain counter, {@code conditional-write} does the same job in one statement. This version
 * exists for when the decision needs application logic between the read and the write.
 */
@Component("for-update")
public class ForUpdateBookingStrategy implements BookingStrategy {

    private final JdbcClient jdbc;
    private final BookingSql bookings;

    public ForUpdateBookingStrategy(JdbcClient jdbc, BookingSql bookings) {
        this.jdbc = jdbc;
        this.bookings = bookings;
    }

    @Override
    @Transactional
    public BookingResult book(long eventId, String userId) {
        int available = jdbc.sql("select available_seats from events where id = :eventId for update")
                .param("eventId", eventId)
                .query(Integer.class)
                .optional()
                .orElseThrow(() -> new EventNotFoundException(eventId));

        if (available <= 0) {
            return BookingResult.soldOut();
        }

        jdbc.sql("update events set available_seats = :remaining where id = :eventId")
                .param("remaining", available - 1)
                .param("eventId", eventId)
                .update();
        return BookingResult.booked(bookings.insertBooking(eventId, userId));
    }
}
