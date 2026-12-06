package com.engineeringwithspringboot.scalingreads.read;

import com.engineeringwithspringboot.scalingreads.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component("naive")
public class NaiveReadStrategy implements ProductReadStrategy {

    private final JdbcClient jdbc;

    NaiveReadStrategy(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(readOnly = true)
    public ProductView getProduct(long productId) {
        var product = jdbc.sql("SELECT id, name, description, price, category_id FROM product WHERE id = :id")
                .param("id", productId)
                .query((rs, _) -> new Object[]{
                        rs.getLong("id"), rs.getString("name"), rs.getString("description"),
                        rs.getBigDecimal("price"), rs.getLong("category_id")
                })
                .optional()
                .orElseThrow(() -> new ProductNotFoundException(productId));

        long categoryId = (long) product[4];
        String categoryName = jdbc.sql("SELECT name FROM category WHERE id = :id")
                .param("id", categoryId)
                .query((rs, _) -> rs.getString("name"))
                .single();

        record Stats(double avg, int count) {}
        var stats = jdbc.sql("SELECT COALESCE(AVG(rating), 0) AS avg_rating, COUNT(*) AS cnt FROM review WHERE product_id = :id")
                .param("id", productId)
                .query((rs, _) -> new Stats(rs.getDouble("avg_rating"), rs.getInt("cnt")))
                .single();

        return new ProductView(
                (long) product[0], (String) product[1], (String) product[2],
                (java.math.BigDecimal) product[3], categoryName,
                stats.avg(), stats.count()
        );
    }
}
