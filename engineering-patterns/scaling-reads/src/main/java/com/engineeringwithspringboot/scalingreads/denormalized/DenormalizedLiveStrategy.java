package com.engineeringwithspringboot.scalingreads.denormalized;

import com.engineeringwithspringboot.scalingreads.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component("denormalized")
public class DenormalizedLiveStrategy implements ProductReadStrategy {

    private final ProductSummaryRepository summaries;
    private final JdbcClient jdbc;

    DenormalizedLiveStrategy(ProductSummaryRepository summaries, JdbcClient jdbc) {
        this.summaries = summaries;
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(readOnly = true)
    public ProductView getProduct(long productId) {
        var s = summaries.findById(productId)
                .orElseThrow(() -> new ProductNotFoundException(productId));
        return new ProductView(s.getProductId(), s.getName(), null,
                s.getPrice(), s.getCategoryName(), s.getAvgRating(), s.getReviewCount());
    }

    @Override
    @Transactional
    public void onProductUpdated(long productId) {
        jdbc.sql("""
                INSERT INTO product_summary (product_id, name, price, category_name, avg_rating, review_count)
                SELECT p.id, p.name, p.price, c.name,
                       COALESCE(AVG(r.rating), 0), COUNT(r.id)
                FROM product p
                JOIN category c ON c.id = p.category_id
                LEFT JOIN review r ON r.product_id = p.id
                WHERE p.id = :id
                GROUP BY p.id, p.name, p.price, c.name
                ON CONFLICT (product_id) DO UPDATE SET
                    name = EXCLUDED.name,
                    price = EXCLUDED.price,
                    category_name = EXCLUDED.category_name,
                    avg_rating = EXCLUDED.avg_rating,
                    review_count = EXCLUDED.review_count
                """)
                .param("id", productId)
                .update();
    }
}
