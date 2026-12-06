package com.engineeringwithspringboot.scalingreads.denormalized;

import com.engineeringwithspringboot.scalingreads.FreshnessContractTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class DenormalizedStaleStrategyTest extends FreshnessContractTest {

    @Override
    protected String strategy() {
        return "denormalized-stale";
    }

    @Override
    protected boolean expectsDescription() {
        return false;
    }

    @BeforeEach
    void populateSummary() {
        jdbc.sql("""
                INSERT INTO product_summary (product_id, name, price, category_name, avg_rating, review_count)
                SELECT p.id, p.name, p.price, c.name, COALESCE(AVG(r.rating), 0), COUNT(r.id)
                FROM product p
                JOIN category c ON c.id = p.category_id
                LEFT JOIN review r ON r.product_id = p.id
                WHERE p.id = :id
                GROUP BY p.id, p.name, p.price, c.name
                """)
                .param("id", productId)
                .update();
    }
}
