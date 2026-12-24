package com.engineeringwithspringboot.scalingreads.cache;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.scalingreads.FreshnessContractTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

class VersionedCacheStrategyTest extends FreshnessContractTest {

    @Autowired
    StringRedisTemplate redis;

    @Override
    protected String strategy() {
        return "versioned-cache";
    }

    @BeforeEach
    void flushCache() {
        redis.getConnectionFactory().getConnection().serverCommands().flushAll();
    }

    /** The row changes behind the strategy's back, with no eviction: only a read served by the cache still says 29.99. */
    @Test
    void secondReadComesFromTheCache() {
        strategy(strategy()).getProduct(productId);
        jdbc.sql("UPDATE product SET price = 49.99 WHERE id = :id").param("id", productId).update();

        assertThat(strategy(strategy()).getProduct(productId).price())
                .as("price on a second read, the row having changed without an eviction")
                .isEqualByComparingTo("29.99");
    }
}
