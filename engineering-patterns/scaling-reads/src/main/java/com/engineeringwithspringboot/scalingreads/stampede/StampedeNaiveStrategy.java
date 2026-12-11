package com.engineeringwithspringboot.scalingreads.stampede;

import com.engineeringwithspringboot.scalingreads.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.ObjectMapper;

import java.time.Duration;

@Component("stampede-naive")
public class StampedeNaiveStrategy implements ProductReadStrategy {

    private static final String KEY_PREFIX = "product:stampede-naive:";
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
    private final ReadMetrics metrics;
    private final CacheMissGate gate;

    StampedeNaiveStrategy(StringRedisTemplate redis, JdbcClient jdbc,
                          ObjectMapper mapper, ReadMetrics metrics, CacheMissGate gate) {
        this.redis = redis;
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.metrics = metrics;
        this.gate = gate;
    }

    @Override
    @Transactional(readOnly = true)
    public ProductView getProduct(long productId) {
        String key = KEY_PREFIX + productId;
        String cached = redis.opsForValue().get(key);
        if (cached != null) {
            return mapper.readValue(cached, ProductView.class);
        }
        gate.afterMiss(key);

        metrics.recordDbRead();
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

        redis.opsForValue().set(key, mapper.writeValueAsString(view), TTL);
        return view;
    }

    @Override
    public void onProductUpdated(long productId) {
        redis.delete(KEY_PREFIX + productId);
    }
}
