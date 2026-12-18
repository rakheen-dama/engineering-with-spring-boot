package com.engineeringwithspringboot.showcase.contention.app.seats;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The map one buyer sees. Other people's holds are "held", never by whom. */
@Component
public class SeatMap {

    /** @param state {@code available}, {@code held-by-you}, {@code held} or {@code sold} */
    public record Place(String label, String row, int number, String state) {
    }

    private final JdbcClient jdbc;

    SeatMap(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** @param buyer who is looking, or null */
    public List<Place> of(long eventId, String buyer) {
        return jdbc.sql("""
                SELECT s.row_label || s.seat_number AS label, s.row_label AS row, s.seat_number AS number,
                       CASE WHEN s.status = 'sold' THEN 'sold'
                            WHEN s.reserved_until IS NULL OR s.reserved_until <= now() THEN 'available'
                            WHEN o.buyer = :buyer THEN 'held-by-you'
                            ELSE 'held' END AS state
                FROM seats s LEFT JOIN orders o ON o.id = s.order_id
                WHERE s.event_id = :event ORDER BY s.row_index, s.seat_number""")
                .param("event", eventId).param("buyer", buyer == null ? "" : buyer).query(Place.class).list();
    }
}
