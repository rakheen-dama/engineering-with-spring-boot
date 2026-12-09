package com.engineeringwithspringboot.redis.counter;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.redis.RedisIntegrationTest;
import io.lettuce.core.api.sync.RedisCommands;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@RedisIntegrationTest
class ProductCatalogTest {

    @Autowired ProductCatalog catalog;
    @Autowired RedisCommands<String, String> redis;

    @Test
    void aProductIsOneHashKey() {
        redis.flushall();
        catalog.save(new Product("42", "Lamp", new BigDecimal("19.99")));

        assertThat(catalog.find("42")).contains(new Product("42", "Lamp", new BigDecimal("19.99")));
        assertThat(redis.type("product:42")).isEqualTo("hash");
        // A small hash is stored as a compact listpack, not a hash table.
        assertThat(redis.objectEncoding("product:42")).isEqualTo("listpack");
    }
}
