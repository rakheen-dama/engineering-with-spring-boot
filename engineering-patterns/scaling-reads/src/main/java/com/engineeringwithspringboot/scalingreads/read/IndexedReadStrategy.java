package com.engineeringwithspringboot.scalingreads.read;

import com.engineeringwithspringboot.scalingreads.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component("indexed")
public class IndexedReadStrategy implements ProductReadStrategy {

    private static final String PRODUCT_VIEW_SQL = """
            SELECT p.id, p.name, p.description, p.price,
                   c.name AS category_name,
                   COALESCE(AVG(r.rating), 0) AS avg_rating,
                   COUNT(r.id) AS review_count
            FROM product p
            JOIN category c ON c.id = p.category_id
            LEFT JOIN review r ON r.product_id = p.id
            WHERE p.id = :id
            GROUP BY p.id, p.name, p.description, p.price, c.name
            """;

    private final JdbcClient jdbc;

    IndexedReadStrategy(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(readOnly = true)
    public ProductView getProduct(long productId) {
        return jdbc.sql(PRODUCT_VIEW_SQL)
                .param("id", productId)
                .query((rs, _) -> new ProductView(
                        rs.getLong("id"),
                        rs.getString("name"),
                        rs.getString("description"),
                        rs.getBigDecimal("price"),
                        rs.getString("category_name"),
                        rs.getDouble("avg_rating"),
                        rs.getInt("review_count")
                ))
                .optional()
                .orElseThrow(() -> new ProductNotFoundException(productId));
    }
}
