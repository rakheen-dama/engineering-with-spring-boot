package com.engineeringwithspringboot.showcase.contention.app.events;

import com.engineeringwithspringboot.showcase.contention.app.seats.SeatLabel;
import com.engineeringwithspringboot.showcase.contention.app.support.InvalidInput;
import com.engineeringwithspringboot.showcase.contention.app.support.NotFound;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Events and what is still for sale. A seated event has no "seats left" counter: every sale would queue on that one
 * row (lesson episode 8). The numbers are counted from the seat rows instead, which is cheap for a few thousand.
 */
@Service
public class Events {

    private static final Logger log = LoggerFactory.getLogger(Events.class);

    /** Live holds count as held only while their deadline lies ahead, whatever the sweeper has marked so far. */
    private static final String AVAILABILITY = """
            SELECT e.id, e.name, e.seat_rows, e.seats_per_row, e.created_at,
                   (SELECT count(*) FROM seats s WHERE s.event_id = e.id)::int AS seats,
                   (SELECT count(*) FROM seats s WHERE s.event_id = e.id AND s.status = 'available'
                      AND (s.reserved_until IS NULL OR s.reserved_until <= now()))::int AS seats_left,
                   coalesce(t.stock, 0) AS standing,
                   coalesce(t.on_hand - (SELECT coalesce(sum(o.standing_quantity), 0) FROM orders o
                      WHERE o.event_id = e.id AND o.status = 'held' AND o.expires_at > now()), 0)::int AS standing_left
            FROM events e LEFT JOIN standing_tiers t ON t.event_id = e.id
            """;

    private final JdbcClient jdbc;

    Events(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** @param seatsLeft neither sold nor held right now; the same for {@code standingLeft} */
    public record Event(long id, String name, int seatRows, int seatsPerRow, Instant createdAt, int seats, int seatsLeft,
                        int standing, int standingLeft) {
    }

    /** What an event sells, without counting what is left: enough to take a hold. */
    public record Offer(long id, int seatRows, Long tierId) {
    }

    public Offer offer(long id) {
        return jdbc.sql("""
                SELECT e.id, e.seat_rows, t.id AS tier_id
                FROM events e LEFT JOIN standing_tiers t ON t.event_id = e.id WHERE e.id = :id""")
                .param("id", id).query(Offer.class).optional()
                .orElseThrow(() -> new NotFound("no event " + id));
    }

    @Transactional
    public Event create(String name, int rows, int seatsPerRow, int standing) {
        if (rows == 0 && standing == 0) {
            throw new InvalidInput("rows", "an event needs at least one row of seats or a standing tier");
        }
        if (rows > 0 && seatsPerRow == 0) {
            throw new InvalidInput("seatsPerRow", "must be at least 1 when there are rows");
        }
        long id = jdbc.sql("""
                INSERT INTO events (name, seat_rows, seats_per_row) VALUES (:name, :rows, :perRow) RETURNING id""")
                .param("name", name.strip()).param("rows", rows).param("perRow", rows == 0 ? 0 : seatsPerRow)
                .query(Long.class).single();
        if (rows > 0) {
            var labels = IntStream.rangeClosed(1, rows).mapToObj(SeatLabel::rowLabel).collect(Collectors.joining(","));
            jdbc.sql("""
                    INSERT INTO seats (event_id, row_index, row_label, seat_number)
                    SELECT :event, r.index, r.label, n
                    FROM unnest(string_to_array(:labels, ',')) WITH ORDINALITY AS r (label, index),
                         generate_series(1, :perRow) AS n
                    ORDER BY r.index, n""")
                    .param("event", id).param("labels", labels).param("perRow", seatsPerRow).update();
        }
        if (standing > 0) {
            jdbc.sql("INSERT INTO standing_tiers (event_id, stock, on_hand) VALUES (:event, :stock, :stock)")
                    .param("event", id).param("stock", standing).update();
        }
        log.info("event {} created: {} rows of {} seats, {} standing", id, rows, seatsPerRow, standing);
        return find(id).orElseThrow();
    }

    /** The newest events first. */
    public List<Event> list(int limit) {
        return jdbc.sql(AVAILABILITY + " ORDER BY e.id DESC LIMIT :limit").param("limit", limit)
                .query(Event.class).list();
    }

    public Event require(long id) {
        return find(id).orElseThrow(() -> new NotFound("no event " + id));
    }

    private Optional<Event> find(long id) {
        return jdbc.sql(AVAILABILITY + " WHERE e.id = :id").param("id", id).query(Event.class).optional();
    }
}
