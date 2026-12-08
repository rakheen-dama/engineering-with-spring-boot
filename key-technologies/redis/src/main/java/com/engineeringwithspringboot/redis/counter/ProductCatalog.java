package com.engineeringwithspringboot.redis.counter;

import io.lettuce.core.api.sync.RedisCommands;
import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Episode 1, the core read/write path. A key is a string; its value has a type. A product is a
 * hash: {@code HSET product:42 name "Lamp" price "19.99"}, read back whole with {@code HGETALL}.
 */
@Component
public class ProductCatalog {

    private final RedisCommands<String, String> redis;

    ProductCatalog(RedisCommands<String, String> redis) {
        this.redis = redis;
    }

    public static String key(String id) {
        return "product:" + id;
    }

    public void save(Product product) {
        redis.hset(key(product.id()), Map.of("name", product.name(), "price", product.price().toPlainString()));
    }

    public Optional<Product> find(String id) {
        var fields = redis.hgetall(key(id));
        if (fields.isEmpty()) return Optional.empty();
        return Optional.of(new Product(id, fields.get("name"), new BigDecimal(fields.get("price"))));
    }
}
