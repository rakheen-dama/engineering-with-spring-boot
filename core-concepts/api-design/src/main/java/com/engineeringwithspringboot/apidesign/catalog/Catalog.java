package com.engineeringwithspringboot.apidesign.catalog;

import com.engineeringwithspringboot.apidesign.errors.ApiException;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Venues, events and tickets: plain SQL, one statement per method. */
@Repository
public class Catalog {

    static final String EVENT_COLUMNS = "id, venue_id, name, description, starts_at, created_at";

    private final JdbcClient jdbc;

    public Catalog(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Event event(long id) {
        return jdbc.sql("SELECT " + EVENT_COLUMNS + " FROM events WHERE id = ?").param(id).query(Event.class)
                .optional().orElseThrow(() -> ApiException.notFound("EVENT_NOT_FOUND", "No event with id " + id));
    }

    public Venue venue(long id) {
        return findVenue(id).orElseThrow(() -> ApiException.notFound("VENUE_NOT_FOUND", "No venue with id " + id));
    }

    public Optional<Venue> findVenue(long id) {
        return jdbc.sql("SELECT id, name, city, address, manager FROM venues WHERE id = ?").param(id)
                .query(Venue.class).optional();
    }

    /** Many venues in one statement: what a batch loader asks for. */
    public List<Venue> venues(Collection<Long> ids) {
        return jdbc.sql("SELECT id, name, city, address, manager FROM venues WHERE id = ANY(?)")
                .param(ids.toArray(Long[]::new)).query(Venue.class).list();
    }

    public List<Ticket> tickets(long eventId) {
        return jdbc.sql("""
                SELECT id, event_id, section, seat, price, booking_id IS NULL AS available
                FROM tickets WHERE event_id = ? ORDER BY id
                """).param(eventId).query(Ticket.class).list();
    }

    public Optional<Ticket> ticket(long id) {
        return jdbc.sql("""
                SELECT id, event_id, section, seat, price, booking_id IS NULL AS available FROM tickets WHERE id = ?
                """).param(id).query(Ticket.class).optional();
    }

    /** The cheapest seat still for sale, or empty when the event is sold out (or has no seats). */
    public Optional<BigDecimal> lowestPrice(long eventId) {
        return Optional.ofNullable(jdbc.sql("SELECT min(price) FROM tickets WHERE event_id = ? AND booking_id IS NULL")
                .param(eventId).query(BigDecimal.class).single());
    }

    public long createVenue(String name, String manager) {
        return jdbc.sql("INSERT INTO venues (name, city, address, manager) VALUES (?, 'Johannesburg', '1 Test Road', ?) RETURNING id")
                .params(name, manager).query(Long.class).single();
    }

    public long createEvent(long venueId, String name, java.time.OffsetDateTime startsAt) {
        return jdbc.sql("INSERT INTO events (venue_id, name, starts_at) VALUES (?, ?, ?) RETURNING id")
                .params(venueId, name, startsAt).query(Long.class).single();
    }
}
