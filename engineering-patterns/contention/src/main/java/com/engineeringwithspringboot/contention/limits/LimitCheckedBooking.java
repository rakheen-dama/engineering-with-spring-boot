package com.engineeringwithspringboot.contention.limits;

import com.engineeringwithspringboot.contention.BookingResult;
import com.engineeringwithspringboot.contention.support.BookingSql;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * "Count what this customer already has, and only book if it's under the limit."
 *
 * <p>Each request inserts a <em>new</em> booking row, so two concurrent requests
 * never write the same row: there's nothing for a conditional write, a row lock
 * or a version check to catch. Both read "3 tickets", both insert, the customer
 * ends up with 5. That's write skew - the conflict is in what they <em>read</em>.
 *
 * <p>Whether this is safe depends only on the isolation level it runs under.
 */
@Component
class LimitCheckedBooking {

    private final JdbcClient jdbc;
    private final BookingSql bookings;

    LimitCheckedBooking(JdbcClient jdbc, BookingSql bookings) {
        this.jdbc = jdbc;
        this.bookings = bookings;
    }

    BookingResult run(long eventId, String userId) {
        bookings.requireEvent(eventId);

        long alreadyBought = jdbc.sql("select count(*) from bookings where event_id = :eventId and user_id = :userId")
                .param("eventId", eventId)
                .param("userId", userId)
                .query(Long.class)
                .single();
        if (alreadyBought >= TicketLimit.MAX_TICKETS_PER_CUSTOMER) {
            return BookingResult.limitReached();
        }

        if (!bookings.takeFromCounter(eventId, 1)) {
            return BookingResult.soldOut();
        }
        return BookingResult.booked(bookings.insertBooking(eventId, userId));
    }
}
