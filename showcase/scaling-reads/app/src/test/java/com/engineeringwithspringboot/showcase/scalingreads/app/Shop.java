package com.engineeringwithspringboot.showcase.scalingreads.app;

import com.engineeringwithspringboot.showcase.scalingreads.app.changes.Changes;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Makes products and changes for the tests, and asks Postgres directly what is true. */
public final class Shop {

    public final JdbcClient jdbc;
    private final Changes changes;

    Shop(ApplicationContext app) {
        this.jdbc = app.getBean(JdbcClient.class);
        this.changes = app.getBean(Changes.class);
    }

    public long product(String price) {
        return jdbc.sql("""
                WITH p AS (INSERT INTO products (sku, name, description, price, category_id)
                           VALUES (:sku, 'a spade', 'digs', :price, 1) RETURNING id, name, price)
                INSERT INTO product_summaries (product_id, category_id, name, price, category_name)
                SELECT id, 1, name, price, 'Hand tools' FROM p RETURNING product_id""")
                .param("sku", "T-" + UUID.randomUUID()).param("price", new BigDecimal(price)).query(Long.class).single();
    }

    public Changes.Saved<Integer> price(long product, String price) {
        return changes.of(product, () -> jdbc.sql("UPDATE product_summaries SET price = :price WHERE product_id = :product")
                .param("price", new BigDecimal(price)).param("product", product).update());
    }

    public int notes() {
        return jdbc.sql("SELECT count(*) FROM pending_refreshes").query(Integer.class).single();
    }

    /** How often the product page was read from Postgres, by anybody, since the server started. */
    public long queries() {
        return jdbc.sql("SELECT coalesce(sum(calls), 0) FROM pg_stat_statements WHERE query LIKE '%/* product-page */%' "
                + "AND query NOT LIKE '%pg_stat_statements%'").query(Long.class).single();
    }
}
