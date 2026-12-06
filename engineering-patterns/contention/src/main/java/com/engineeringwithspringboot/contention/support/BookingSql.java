package com.engineeringwithspringboot.contention.support;

import com.engineeringwithspringboot.contention.EventNotFoundException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Small SQL building blocks shared by several strategies. Each method runs inside
 * the caller's transaction. The interesting SQL lives in the strategies themselves.
 */
@Component
public class BookingSql {

    private final JdbcClient jdbc;

    public BookingSql(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void requireEvent(long eventId) {
        long found = jdbc.sql("select count(*) from events where id = :eventId")
                .param("eventId", eventId)
                .query(Long.class)
                .single();
        if (found == 0) {
            throw new EventNotFoundException(eventId);
        }
    }

    /**
     * The episode-2 conditional write: decrement only if enough seats remain.
     * Returns false (zero rows changed - not an error!) when there aren't.
     */
    public boolean takeFromCounter(long eventId, int seats) {
        return jdbc.sql("""
                        update events
                        set available_seats = available_seats - :seats
                        where id = :eventId
                          and available_seats >= :seats
                        """)
                .param("seats", seats)
                .param("eventId", eventId)
                .update() == 1;
    }

    public long insertBooking(long eventId, String userId) {
        return jdbc.sql("""
                        insert into bookings (event_id, user_id, created_at)
                        values (:eventId, :userId, now())
                        returning id
                        """)
                .param("eventId", eventId)
                .param("userId", userId)
                .query(Long.class)
                .single();
    }

    public long insertSeatBooking(long eventId, long seatId, String userId) {
        return jdbc.sql("""
                        insert into bookings (event_id, seat_id, user_id, created_at)
                        values (:eventId, :seatId, :userId, now())
                        returning id
                        """)
                .param("eventId", eventId)
                .param("seatId", seatId)
                .param("userId", userId)
                .query(Long.class)
                .single();
    }
}
