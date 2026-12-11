package com.engineeringwithspringboot.contention.strategy;

import com.engineeringwithspringboot.contention.BookingResult;
import com.engineeringwithspringboot.contention.BookingStrategy;
import com.engineeringwithspringboot.contention.EventNotFoundException;
import com.engineeringwithspringboot.contention.support.BookingSql;
import com.engineeringwithspringboot.contention.support.TransactionRetrier;
import com.engineeringwithspringboot.contention.support.VersionConflictException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionDefinition;

/**
 * Episode 5: optimistic concurrency control.
 *
 * <p>Read the row <em>and its version</em>, decide in Java, then write back only
 * if the version is still the one we read. Zero rows changed means someone got
 * there first: roll back and retry with fresh data.
 *
 * <p>Note that we write back the value Java computed - exactly what the naive
 * strategy does - and it's still safe, because the version check guards it.
 *
 * <p>JPA's {@code @Version} does the same thing for you. This repo spells the SQL
 * out because the SQL is the lesson (and because a {@code @Version} on {@code Event}
 * would quietly fix episode 1 too).
 *
 * <p>Cost: under heavy contention most attempts lose and retry. Compare with
 * {@code pessimistic} in k6 to see where the crossover is.
 */
@Component("optimistic")
public class OptimisticBookingStrategy implements BookingStrategy {

    static final int MAX_ATTEMPTS = 200;

    private record Snapshot(int availableSeats, long version) {
    }

    private final JdbcClient jdbc;
    private final BookingSql bookings;
    private final TransactionRetrier retrier;

    public OptimisticBookingStrategy(JdbcClient jdbc, BookingSql bookings, TransactionRetrier retrier) {
        this.jdbc = jdbc;
        this.bookings = bookings;
        this.retrier = retrier;
    }

    @Override
    public BookingResult book(long eventId, String userId) {
        return retrier.execute("optimistic", TransactionDefinition.ISOLATION_READ_COMMITTED, MAX_ATTEMPTS,
                () -> attempt(eventId, userId));
    }

    private BookingResult attempt(long eventId, String userId) {
        var snapshot = jdbc.sql("select available_seats, version from events where id = :eventId")
                .param("eventId", eventId)
                .query((rs, rowNum) -> new Snapshot(rs.getInt("available_seats"), rs.getLong("version")))
                .optional()
                .orElseThrow(() -> new EventNotFoundException(eventId));

        if (snapshot.availableSeats() <= 0) {
            return BookingResult.soldOut();
        }

        int rowsChanged = jdbc.sql("""
                        update events
                        set available_seats = :remaining,
                            version = version + 1
                        where id = :eventId
                          and version = :versionWeRead
                        """)
                .param("remaining", snapshot.availableSeats() - 1)
                .param("eventId", eventId)
                .param("versionWeRead", snapshot.version())
                .update();

        if (rowsChanged == 0) {
            throw new VersionConflictException("Event %d changed since version %d".formatted(eventId, snapshot.version()));
        }
        return BookingResult.booked(bookings.insertBooking(eventId, userId));
    }
}
