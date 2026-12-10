package com.engineeringwithspringboot.cdc.shipping;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Episode 6: the order service. Only {@link #ship} means "an order shipped"; the other writes only change data. */
@Component
public class Orders {

    private final JdbcClient jdbc;

    Orders(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public long place(String customerEmail) {
        return jdbc.sql("INSERT INTO orders (customer_email, status) VALUES (:email, 'PROCESSING') RETURNING id")
                .param("email", customerEmail).query(Long.class).single();
    }

    /**
     * Ships the order. The status change and the {@code OrderShipped} fact commit together or not at all: the
     * outbox row exists exactly when an order really shipped, and carries an id consumers can deduplicate on.
     */
    @Transactional
    public void ship(long orderId) {
        int shipped = jdbc.sql("UPDATE orders SET status = 'SHIPPED' WHERE id = :id AND status = 'PROCESSING'")
                .param("id", orderId).update();
        if (shipped == 0) throw new IllegalStateException("order " + orderId + " is not PROCESSING");
        jdbc.sql("""
                        INSERT INTO outbox_events (event_id, event_type, aggregate_id)
                        VALUES (:eventId, 'OrderShipped', :orderId)
                        """)
                .param("eventId", UUID.randomUUID()).param("orderId", orderId).update();
    }

    /** An order shipped (and emailed about) by the old system, imported with its old lowercase status. */
    public long importLegacyShipped(String customerEmail) {
        return jdbc.sql("INSERT INTO orders (customer_email, status) VALUES (:email, 'shipped') RETURNING id")
                .param("email", customerEmail).query(Long.class).single();
    }

    /** A one-off data repair: normalise the imported statuses. Nobody ships anything. */
    public int normaliseLegacyStatuses() {
        return jdbc.sql("UPDATE orders SET status = 'SHIPPED' WHERE status = 'shipped'").update();
    }
}
