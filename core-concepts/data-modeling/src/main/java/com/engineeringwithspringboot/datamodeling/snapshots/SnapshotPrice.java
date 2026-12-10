package com.engineeringwithspringboot.datamodeling.snapshots;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * ✅ The order line copies the unit price when the order is placed. That copy is a record of what happened, not
 * a second home for the product's price, so a later price change rightly leaves it alone.
 */
@Component("snapshot-price")
class SnapshotPrice implements Orders {

    private final JdbcClient jdbc;

    SnapshotPrice(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public long createProduct(String name, int priceCents) {
        return jdbc.sql("INSERT INTO snapshot_price.products (name, price_cents) VALUES (?, ?) RETURNING id")
                .params(name, priceCents).query(Long.class).single();
    }

    @Override
    @Transactional
    public long placeOrder(long productId, int quantity) {
        long order = jdbc.sql("INSERT INTO snapshot_price.orders DEFAULT VALUES RETURNING id").query(Long.class).single();
        jdbc.sql("""
                INSERT INTO snapshot_price.order_lines (order_id, product_id, quantity, unit_price_cents)
                SELECT ?, id, ?, price_cents FROM snapshot_price.products WHERE id = ?
                """).params(order, quantity, productId).update();
        return order;
    }

    @Override
    public void changePrice(long productId, int priceCents) {
        jdbc.sql("UPDATE snapshot_price.products SET price_cents = ? WHERE id = ?").params(priceCents, productId).update();
    }

    @Override
    public long totalCents(long orderId) {
        return jdbc.sql("SELECT sum(quantity * unit_price_cents) FROM snapshot_price.order_lines WHERE order_id = ?")
                .param(orderId).query(Long.class).single();
    }

    @Override
    public String schema() {
        return "snapshot_price";
    }
}
