package com.engineeringwithspringboot.apidesign.booking;

import com.engineeringwithspringboot.apidesign.catalog.Catalog;
import com.engineeringwithspringboot.apidesign.errors.ApiException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Bookings take real seats: each booked ticket points at its booking. */
@Repository
public class Bookings {

    static final String COLUMNS = "id, event_id, user_name AS user, section, quantity, total, status";

    private final JdbcClient jdbc;
    private final Catalog catalog;

    public Bookings(JdbcClient jdbc, Catalog catalog) {
        this.jdbc = jdbc;
        this.catalog = catalog;
    }

    /** Claims {@code quantity} free seats in the section, or none at all (409 SEAT_UNAVAILABLE). */
    @Transactional
    public Booking book(String user, long eventId, BookingRequest request) {
        catalog.event(eventId);
        record Seat(long id, BigDecimal price) {
        }
        var seats = jdbc.sql("""
                SELECT id, price FROM tickets
                WHERE event_id = ? AND section = ? AND booking_id IS NULL
                ORDER BY id LIMIT ? FOR UPDATE SKIP LOCKED
                """).params(eventId, request.section(), request.quantity()).query(Seat.class).list();
        if (seats.size() < request.quantity()) {
            throw ApiException.conflict("SEAT_UNAVAILABLE", "Section %s has only %d seats left"
                    .formatted(request.section(), seats.size()));
        }
        var total = seats.stream().map(Seat::price).reduce(BigDecimal.ZERO, BigDecimal::add);
        long id = jdbc.sql("""
                INSERT INTO bookings (event_id, user_name, section, quantity, total) VALUES (?, ?, ?, ?, ?) RETURNING id
                """).params(eventId, user, request.section(), request.quantity(), total).query(Long.class).single();
        jdbc.sql("UPDATE tickets SET booking_id = ? WHERE id = ANY(?)")
                .params(id, seats.stream().map(Seat::id).toArray(Long[]::new)).update();
        return find(id).orElseThrow();
    }

    public Optional<Booking> find(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM bookings WHERE id = ?").param(id).query(Booking.class).optional();
    }

    public List<Booking> of(String user) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM bookings WHERE user_name = ? ORDER BY id DESC LIMIT 100")
                .param(user).query(Booking.class).list();
    }

    /** Cancels the booking and puts its seats back on sale. Cancelling twice changes nothing. */
    @Transactional
    public void cancel(long id) {
        if (jdbc.sql("UPDATE bookings SET status = 'CANCELLED' WHERE id = ? AND status <> 'CANCELLED'").param(id).update() > 0) {
            jdbc.sql("UPDATE tickets SET booking_id = NULL WHERE booking_id = ?").param(id).update();
        }
    }
}
