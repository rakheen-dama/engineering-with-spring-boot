package com.engineeringwithspringboot.scalingreads.cache;

import com.engineeringwithspringboot.scalingreads.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.ObjectMapper;

import java.time.Duration;

@Component("versioned-cache")
public class VersionedCacheStrategy implements ProductReadStrategy {

    private static final String KEY_PREFIX = "product:view:";
    private static final Duration TTL = Duration.ofMinutes(5);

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

    private final StringRedisTemplate redis;
    private final JdbcClient jdbc;
    private final ObjectMapper mapper;

    VersionedCacheStrategy(StringRedisTemplate redis, JdbcClient jdbc, ObjectMapper mapper) {
        this.redis = redis;
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    @Override
    @Transactional(readOnly = true)
    public ProductView getProduct(long productId) {
        String key = KEY_PREFIX + productId;
        String cached = redis.opsForValue().get(key);
        if (cached != null) {
            return deserialize(cached);
        }

        var view = jdbc.sql(PRODUCT_VIEW_SQL)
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

        redis.opsForValue().set(key, serialize(view), TTL);
        return view;
    }

    @Override
    public void onProductUpdated(long productId) {
        redis.delete(KEY_PREFIX + productId);
    }

    private String serialize(ProductView view) {
        return mapper.writeValueAsString(view);
    }

    private ProductView deserialize(String json) {
        return mapper.readValue(json, ProductView.class);
    }
}
