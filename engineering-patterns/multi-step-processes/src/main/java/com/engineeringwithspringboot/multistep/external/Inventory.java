package com.engineeringwithspringboot.multistep.external;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Fake warehouse stock system. Reservations take an optional idempotency key. */
@Component
public class Inventory {

    private final JdbcClient jdbc;
    private final ExternalSystem external;

    public Inventory(JdbcClient jdbc, ExternalSystem external) {
        this.jdbc = jdbc;
        this.external = external;
    }

    /** Takes stock for an order. Throws {@link PermanentFailure} if there isn't enough. */
    public void reserve(long orderId, String sku, int quantity, @Nullable String idempotencyKey) {
        external.run(() -> {
            // Claim the key first: a repeat with the same key inserts nothing and stops here.
            int claimed = jdbc.sql("""
                            insert into reservations (order_id, sku, quantity, idempotency_key)
                            values (:orderId, :sku, :quantity, :key)
                            on conflict (idempotency_key) do nothing
                            """)
                    .param("orderId", orderId)
                    .param("sku", sku)
                    .param("quantity", quantity)
                    .param("key", idempotencyKey)
                    .update();
            if (claimed == 0) {
                return;
            }
            int taken = jdbc.sql("update stock set available = available - :quantity where sku = :sku and available >= :quantity")
                    .param("quantity", quantity)
                    .param("sku", sku)
                    .update();
            if (taken == 0) {
                // Rolls back the reservation row too: the whole call did nothing.
                throw new PermanentFailure("out of stock: " + sku);
            }
        });
    }

    /** Gives back everything still reserved for the order. Safe to repeat: released rows are skipped. */
    public void release(long orderId) {
        external.run(() -> jdbc.sql("""
                        with released as (
                            update reservations set released_at = now()
                            where order_id = :orderId and released_at is null
                            returning sku, quantity
                        )
                        update stock s set available = s.available + r.total
                        from (select sku, sum(quantity) as total from released group by sku) r
                        where s.sku = r.sku
                        """)
                .param("orderId", orderId)
                .update());
    }

    public void addSku(String sku, int available) {
        jdbc.sql("""
                        insert into stock (sku, available) values (:sku, :available)
                        on conflict (sku) do update set available = excluded.available
                        """)
                .param("sku", sku)
                .param("available", available)
                .update();
    }
}
