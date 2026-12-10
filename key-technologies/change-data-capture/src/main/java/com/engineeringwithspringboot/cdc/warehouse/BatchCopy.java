package com.engineeringwithspringboot.cdc.warehouse;

import com.engineeringwithspringboot.cdc.Target;
import java.math.BigDecimal;
import java.util.HashSet;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * ❌ The nightly batch: read the whole products table, record any version the warehouse hasn't seen, and write
 * a tombstone for products that have disappeared since last time. It even catches deletes, by diffing.
 * What it cannot catch: versions that came and went between two runs (a price that changed twice overnight
 * shows only its last value). And each run reads every row in the table, changed or not.
 */
@Component("batch-copy")
class BatchCopy implements WarehouseLoad {

    record Product(long id, String name, BigDecimal price, long version) {
    }

    private final JdbcClient source;
    private final JdbcClient warehouse;

    BatchCopy(JdbcClient source, Target target) {
        this.source = source;
        this.warehouse = target.warehouse();
    }

    @Override
    public String name() {
        return "batch-copy";
    }

    @Override
    public synchronized void load() {
        var products = source.sql("SELECT id, name, price, version FROM products").query(Product.class).list();
        var present = new HashSet<Long>();
        for (var p : products) {
            present.add(p.id());
            insert(p, false);
        }
        // Deletes: products the warehouse still has as live, that are no longer in the source.
        var live = warehouse.sql("""
                        SELECT DISTINCT ON (product_id) product_id AS id, name, price, version, deleted
                        FROM product_history WHERE loaded_by = 'batch-copy'
                        ORDER BY product_id, version DESC, deleted DESC
                        """)
                .query((rs, _) -> rs.getBoolean("deleted") ? null
                        : new Product(rs.getLong("id"), rs.getString("name"), rs.getBigDecimal("price"), rs.getLong("version")))
                .list();
        for (var p : live) {
            if (p != null && !present.contains(p.id())) insert(p, true);
        }
    }

    private void insert(Product p, boolean deleted) {
        warehouse.sql("""
                        INSERT INTO product_history (loaded_by, product_id, version, deleted, name, price)
                        VALUES ('batch-copy', :id, :version, :deleted, :name, :price) ON CONFLICT DO NOTHING
                        """)
                .param("id", p.id()).param("version", p.version()).param("deleted", deleted)
                .param("name", p.name()).param("price", p.price()).update();
    }
}
