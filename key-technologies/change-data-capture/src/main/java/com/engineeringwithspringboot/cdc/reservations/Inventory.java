package com.engineeringwithspringboot.cdc.reservations;

import java.time.Duration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Episode 8: stock and the reservations that hold it. */
@Component
public class Inventory {

    private final JdbcClient jdbc;

    Inventory(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void restock(String sku, int available) {
        jdbc.sql("INSERT INTO stock (sku, available) VALUES (:sku, :n) ON CONFLICT (sku) DO UPDATE SET available = :n")
                .param("sku", sku).param("n", available).update();
    }

    public int available(String sku) {
        return jdbc.sql("SELECT available FROM stock WHERE sku = :sku").param("sku", sku).query(Integer.class).single();
    }

    /** Takes the stock and records the hold. Joins the caller's transaction if there is one. */
    @Transactional
    long reserve(String strategy, String sku, int qty, Duration hold) {
        int taken = jdbc.sql("UPDATE stock SET available = available - :qty WHERE sku = :sku AND available >= :qty")
                .param("qty", qty).param("sku", sku).update();
        if (taken == 0) throw new IllegalStateException("not enough " + sku);
        return jdbc.sql("""
                        INSERT INTO reservations (strategy, sku, qty, expires_at)
                        VALUES (:strategy, :sku, :qty, now() + make_interval(secs => :seconds)) RETURNING id
                        """)
                .param("strategy", strategy).param("sku", sku).param("qty", qty)
                .param("seconds", hold.toMillis() / 1000.0).query(Long.class).single();
    }

    record Held(String sku, int qty) {
    }

    /** Gives the stock back, exactly once: only the caller that sets released_at adds the quantity back. */
    @Transactional
    public boolean release(long reservationId) {
        var held = jdbc.sql("""
                        UPDATE reservations SET released_at = now()
                        WHERE id = :id AND released_at IS NULL RETURNING sku, qty
                        """)
                .param("id", reservationId).query(Held.class).optional();
        held.ifPresent(h -> jdbc.sql("UPDATE stock SET available = available + :qty WHERE sku = :sku")
                .param("qty", h.qty()).param("sku", h.sku()).update());
        return held.isPresent();
    }

    public int releases(String sku) {
        return jdbc.sql("SELECT count(*) FROM reservations WHERE sku = :sku AND released_at IS NOT NULL")
                .param("sku", sku).query(Integer.class).single();
    }
}
