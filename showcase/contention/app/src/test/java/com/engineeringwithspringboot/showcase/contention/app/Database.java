package com.engineeringwithspringboot.showcase.contention.app;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** What the database says, read by the tests themselves rather than through the app's own queries. */
public final class Database {

    private final JdbcClient jdbc;

    public Database(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Seats of an event held by a live hold, per order: {@code "<order>: A1,A2"}. */
    public int liveSeats(long event, String buyer) {
        return jdbc.sql("""
                SELECT count(*) FROM seats s JOIN orders o ON o.id = s.order_id
                WHERE s.event_id = :event AND o.buyer = :buyer AND s.status = 'available' AND s.reserved_until > now()""")
                .param("event", event).param("buyer", buyer).query(Integer.class).single();
    }

    /** The seats whose row points to this order. */
    public List<String> seatsOf(UUID order) {
        return jdbc.sql("""
                SELECT row_label || seat_number FROM seats WHERE order_id = :order ORDER BY row_index, seat_number""")
                .param("order", order).query(String.class).list();
    }

    /** Orders that exist for an event, whatever their state. */
    public int orders(long event) {
        return count("SELECT count(*) FROM orders WHERE event_id = ?", event);
    }

    public int tickets(long event) {
        return count("SELECT count(*) FROM tickets WHERE event_id = ?", event);
    }

    public int seatsSold(long event) {
        return count("SELECT count(*) FROM seats WHERE event_id = ? AND status = 'sold'", event);
    }

    public int onHand(long event) {
        return count("SELECT on_hand FROM standing_tiers WHERE event_id = ?", event);
    }

    public int pool(long event) {
        return count("SELECT count(*) FROM reservation_units u JOIN standing_tiers t ON t.id = u.tier_id WHERE t.event_id = ?",
                event);
    }

    public int standingHeld(long event) {
        return count("""
                SELECT coalesce(sum(standing_quantity), 0) FROM orders
                WHERE event_id = ? AND status = 'held' AND expires_at > now()""", event);
    }

    /** Moves a hold's deadline into the past: what time does by itself, without the test waiting for it. */
    public void lapse(UUID order) {
        expireIn(order, Duration.ofSeconds(-1));
    }

    public void expireIn(UUID order, Duration left) {
        for (var sql : List.of("UPDATE orders SET expires_at = clock_timestamp() + :left * interval '1 ms' WHERE id = :order",
                """
                WITH mine AS MATERIALIZED (       -- in seat order, like everybody else (LockOrder)
                    SELECT id FROM seats WHERE order_id = :order ORDER BY row_index, seat_number FOR UPDATE)
                UPDATE seats SET reserved_until = clock_timestamp() + :left * interval '1 ms' WHERE id IN (SELECT id FROM mine)""")) {
            jdbc.sql(sql).param("left", left.toMillis()).param("order", order).update();
        }
    }

    private int count(String sql, long event) {
        return jdbc.sql(sql).param(event).query(Integer.class).single();
    }
}
