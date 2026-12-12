package com.engineeringwithspringboot.scalingreads.stampede;

import com.engineeringwithspringboot.scalingreads.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

@Component("coalesced")
public class CoalescedCacheStrategy implements ProductReadStrategy {

    private static final String KEY_PREFIX = "product:coalesced:";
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
    private final ConcurrentHashMap<String, CompletableFuture<ProductView>> inflight = new ConcurrentHashMap<>();

    CoalescedCacheStrategy(StringRedisTemplate redis, JdbcClient jdbc,
                           ObjectMapper mapper, ReadMetrics metrics, CacheMissGate gate) {
        this.redis = redis;
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.metrics = metrics;
        this.gate = gate;
    }

    @Override
    public ProductView getProduct(long productId) {
        String key = KEY_PREFIX + productId;
        String cached = redis.opsForValue().get(key);
        if (cached != null) {
            return mapper.readValue(cached, ProductView.class);
        }
        gate.afterMiss(key);

        var promise = new CompletableFuture<ProductView>();
        var existing = inflight.putIfAbsent(key, promise);
        if (existing != null) {
            return existing.join();
        }

        try {
            // Look again before loading: a reader that missed just before the previous load filled the cache can get
            // here after that load has finished and left the in-flight map. The fill happened before the leave, so the
            // cache has the view by now.
            String filled = redis.opsForValue().get(key);
            ProductView view;
            if (filled != null) {
                view = mapper.readValue(filled, ProductView.class);
            } else {
                view = fetchFromDb(productId);
                redis.opsForValue().set(key, mapper.writeValueAsString(view), TTL);
            }
            promise.complete(view);
            return view;
        } catch (Exception e) {
            promise.completeExceptionally(e);
            throw e instanceof RuntimeException re ? re : new RuntimeException(e);
        } finally {
            inflight.remove(key);
        }
    }

    @Override
    public void onProductUpdated(long productId) {
        redis.delete(KEY_PREFIX + productId);
    }

    private ProductView fetchFromDb(long productId) {
        metrics.recordDbRead();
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
