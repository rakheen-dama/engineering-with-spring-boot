package com.engineeringwithspringboot.datamodeling.snapshots;

import com.engineeringwithspringboot.datamodeling.db.SqlState;
import com.engineeringwithspringboot.datamodeling.web.NotFound;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** ❌ Fully normalized: an order line points at the product, and the total uses whatever the price is today. */
@Component("live-price")
class LivePrice implements Orders {

    private final JdbcClient jdbc;

    LivePrice(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public long createProduct(String name, int priceCents) {
        return jdbc.sql("INSERT INTO live_price.products (name, price_cents) VALUES (?, ?) RETURNING id")
                .params(name, priceCents).query(Long.class).single();
    }

    @Override
    @Transactional
    public long placeOrder(long productId, int quantity) {
        long order = jdbc.sql("INSERT INTO live_price.orders DEFAULT VALUES RETURNING id").query(Long.class).single();
        try {
            jdbc.sql("INSERT INTO live_price.order_lines (order_id, product_id, quantity) VALUES (?, ?, ?)")
                    .params(order, productId, quantity).update();
        } catch (DataIntegrityViolationException e) {
            // The product's foreign key refused it; the order rolls back. Any other refusal is not a missing product.
            if (SqlState.of(e).equals(SqlState.FOREIGN_KEY_VIOLATION)) throw new NotFound("no product " + productId);
            throw e;
        }
        return order;
    }

    @Override
    public void changePrice(long productId, int priceCents) {
        jdbc.sql("UPDATE live_price.products SET price_cents = ? WHERE id = ?").params(priceCents, productId).update();
    }

    @Override
    public long totalCents(long orderId) {
        return jdbc.sql("""
                SELECT coalesce(sum(l.quantity::bigint * p.price_cents), 0)
                FROM live_price.orders o
                LEFT JOIN live_price.order_lines l ON l.order_id = o.id
                LEFT JOIN live_price.products p ON p.id = l.product_id
                WHERE o.id = ? GROUP BY o.id
                """).param(orderId).query(Long.class).optional().orElseThrow(() -> new NotFound("no order " + orderId));
    }

    @Override
    public String schema() {
        return "live_price";
    }
}
