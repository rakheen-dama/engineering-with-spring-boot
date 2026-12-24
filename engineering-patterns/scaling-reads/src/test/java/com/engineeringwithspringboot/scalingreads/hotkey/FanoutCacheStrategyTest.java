package com.engineeringwithspringboot.scalingreads.hotkey;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.scalingreads.HotKeyContractTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class FanoutCacheStrategyTest extends HotKeyContractTest {

    @Override
    protected String strategy() {
        return "fanout";
    }

    @Override
    protected int minDistinctKeys() {
        return FanoutCacheStrategy.REPLICAS;
    }

    @BeforeEach
    void flushCache() {
        redis.getConnectionFactory().getConnection().serverCommands().flushAll();
        readMetrics.reset();
    }

    /**
     * The freshness contract reads one copy picked at random, so it would rarely notice an eviction that misses some.
     * Here every copy holds the old answer before the write.
     */
    @Test
    void afterAnUpdate_noCopyIsLeft() {
        String copies = "product:fanout:" + productId + ":*";
        for (int i = 0; i < 1_000 && redis.keys(copies).size() < FanoutCacheStrategy.REPLICAS; i++) {
            strategy(strategy()).getProduct(productId);
        }
        assertThat(redis.keys(copies)).as("copies before the update").hasSize(FanoutCacheStrategy.REPLICAS);

        strategy(strategy()).onProductUpdated(productId);

        assertThat(redis.keys(copies)).as("copies left after the update").isEmpty();
    }
}
