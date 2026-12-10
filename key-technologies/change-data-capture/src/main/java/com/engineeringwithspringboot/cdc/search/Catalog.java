package com.engineeringwithspringboot.cdc.search;

import java.math.BigDecimal;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** The source of truth: product writes to Postgres. Every strategy writes here; only dual-write also writes elsewhere. */
@Component
public class Catalog {

    public record Row(long id, String name, BigDecimal price, long version) {
        public ProductDoc doc() {
            return new ProductDoc(name, price, version);
        }
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final ObjectProvider<CatalogHook> hook;

    Catalog(JdbcClient jdbc, TransactionTemplate tx, ObjectProvider<CatalogHook> hook) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.hook = hook;
    }

    public Row create(String name, BigDecimal price) {
        return jdbc.sql("INSERT INTO products (name, price) VALUES (:name, :price) RETURNING id, name, price, version")
                .param("name", name).param("price", price).query(Row.class).single();
    }

    public Row reprice(long id, BigDecimal price) {
        return tx.execute(status -> {
            var row = jdbc.sql("""
                            UPDATE products SET price = :price, version = version + 1, updated_at = now()
                            WHERE id = :id RETURNING id, name, price, version
                            """)
                    .param("price", price).param("id", id).query(Row.class).single();
            hook.ifAvailable(h -> h.beforeCommit(id, row.version()));
            return row;
        });
    }

    public Row delete(long id) {
        return jdbc.sql("DELETE FROM products WHERE id = :id RETURNING id, name, price, version")
                .param("id", id).query(Row.class).single();
    }
}
