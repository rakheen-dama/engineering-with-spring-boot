package com.engineeringwithspringboot.datamodeling.snapshots;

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
        jdbc.sql("INSERT INTO live_price.order_lines (order_id, product_id, quantity) VALUES (?, ?, ?)")
                .params(order, productId, quantity).update();
        return order;
    }

    @Override
    public void changePrice(long productId, int priceCents) {
        jdbc.sql("UPDATE live_price.products SET price_cents = ? WHERE id = ?").params(priceCents, productId).update();
    }

    @Override
    public long totalCents(long orderId) {
        return jdbc.sql("""
                SELECT sum(l.quantity * p.price_cents)
                FROM live_price.order_lines l JOIN live_price.products p ON p.id = l.product_id
                WHERE l.order_id = ?
                """).param(orderId).query(Long.class).single();
    }

    @Override
    public String schema() {
        return "live_price";
    }
}
