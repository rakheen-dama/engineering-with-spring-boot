package com.engineeringwithspringboot.contention.holds;

import com.engineeringwithspringboot.contention.support.BookingSql;
import com.engineeringwithspringboot.contention.support.FailureInjector;
import com.engineeringwithspringboot.contention.support.FailurePoint;
import java.time.Duration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Episode 7, option A: the lease is two columns on the seat row.
 *
 * <p>Taking it is the episode-2 conditional write again: claim the seat only if
 * nobody holds it or their hold has lapsed. Expiry lives in the WHERE clause,
 * so no cleanup job is needed for correctness.
 *
 * <p>Confirming is one transaction in one database. If the process dies halfway,
 * the whole thing rolls back and the buyer's hold is still there.
 */
@Component("lease-db")
public class DatabaseLeaseStrategy implements SeatHoldStrategy {

    private final JdbcClient jdbc;
    private final BookingSql bookings;
    private final FailureInjector failures;

    DatabaseLeaseStrategy(JdbcClient jdbc, BookingSql bookings, FailureInjector failures) {
        this.jdbc = jdbc;
        this.bookings = bookings;
        this.failures = failures;
    }

    @Override
    @Transactional
    public boolean hold(long seatId, String userId, Duration ttl) {
        return jdbc.sql("""
                        update seats
                        set reserved_by = :userId,
                            reserved_until = now() + :ttlSeconds * interval '1 second'
                        where id = :seatId
                          and status = 'available'
                          and (reserved_until is null or reserved_until < now() or reserved_by = :userId)
                        """)
                .param("userId", userId)
                .param("ttlSeconds", ttl.toMillis() / 1000.0)
                .param("seatId", seatId)
                .update() == 1;
    }

    @Override
    @Transactional
    public boolean confirm(long seatId, String userId) {
        var eventId = jdbc.sql("""
                        update seats
                        set status = 'sold', user_id = :userId, reserved_by = null, reserved_until = null
                        where id = :seatId
                          and status = 'available'
                          and reserved_by = :userId
                          and reserved_until > now()
                        returning event_id
                        """)
                .param("userId", userId)
                .param("seatId", seatId)
                .query(Long.class)
                .optional();
        if (eventId.isEmpty()) {
            return false;
        }

        failures.maybeCrash(FailurePoint.CONFIRM_BETWEEN_WRITES);  // a crash here rolls everything back

        bookings.takeFromCounter(eventId.get(), 1);
        bookings.insertSeatBooking(eventId.get(), seatId, userId);
        return true;
    }
}
