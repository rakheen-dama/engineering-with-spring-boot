package com.engineeringwithspringboot.contention.limits;

import com.engineeringwithspringboot.contention.BookingResult;
import com.engineeringwithspringboot.contention.BookingStrategy;
import com.engineeringwithspringboot.contention.support.BookingSql;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

/**
 * Episode 6, fix B: give the cross-row rule one row to collide on.
 *
 * <p>A {@code customer_ticket_counts} row per (event, customer) turns write skew
 * back into ordinary same-row contention, which a conditional write handles at
 * READ COMMITTED with no retries:
 *
 * <pre>
 * INSERT ... ON CONFLICT (event_id, user_id)
 * DO UPDATE SET tickets = tickets + 1 WHERE tickets &lt; 4
 * </pre>
 */
@Component("limit-customer-counter")
public class LimitCustomerCounterStrategy implements BookingStrategy {

    private final JdbcClient jdbc;
    private final BookingSql bookings;

    LimitCustomerCounterStrategy(JdbcClient jdbc, BookingSql bookings) {
        this.jdbc = jdbc;
        this.bookings = bookings;
    }

    @Override
    @Transactional
    public BookingResult book(long eventId, String userId) {
        bookings.requireEvent(eventId);

        int counted = jdbc.sql("""
                        insert into customer_ticket_counts as c (event_id, user_id, tickets)
                        values (:eventId, :userId, 1)
                        on conflict (event_id, user_id)
                        do update set tickets = c.tickets + 1
                        where c.tickets < :max
                        """)
                .param("eventId", eventId)
                .param("userId", userId)
                .param("max", TicketLimit.MAX_TICKETS_PER_CUSTOMER)
                .update();
        if (counted == 0) {
            return BookingResult.limitReached();
        }

        if (!bookings.takeFromCounter(eventId, 1)) {
            // Sold out: undo the per-customer increment along with everything else.
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return BookingResult.soldOut();
        }
        return BookingResult.booked(bookings.insertBooking(eventId, userId));
    }
}
