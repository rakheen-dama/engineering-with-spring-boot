package com.engineeringwithspringboot.scalingreads;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

public abstract class HotKeyContractTest extends FreshnessContractTest {

    @Autowired
    protected ReadMetrics readMetrics;

    @Autowired
    protected StringRedisTemplate redis;

    protected abstract int minDistinctKeys();

    @Test
    void manyReads_keyDistribution() throws Exception {
        redis.getConnectionFactory().getConnection().serverCommands().flushAll();
        readMetrics.reset();

        strategy(strategy()).getProduct(productId);

        int reads = 100;
        for (int i = 0; i < reads; i++) {
            strategy(strategy()).getProduct(productId);
        }

        int distinctKeys = readMetrics.keyAccessCounts().size();
        assertThat(distinctKeys)
                .as("distinct cache keys used across %d reads", reads)
                .isGreaterThanOrEqualTo(minDistinctKeys());
    }
}
