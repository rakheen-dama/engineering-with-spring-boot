package com.engineeringwithspringboot.scalingreads;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

public abstract class StampedeContractTest extends FreshnessContractTest {

    @Autowired
    protected ReadMetrics readMetrics;

    @Autowired
    protected StringRedisTemplate redis;

    protected abstract int maxDbReadsOnStampede();

    @Test
    void concurrentColdCacheReads_dbHitCount() throws Exception {
        redis.getConnectionFactory().getConnection().serverCommands().flushAll();
        readMetrics.reset();

        int concurrency = 20;
        var outcomes = Race.run(concurrency, _ -> strategy(strategy()).getProduct(productId));

        var views = Race.values(outcomes);
        assertThat(views).hasSize(concurrency);
        assertThat(views).allSatisfy(v -> assertThat(v.id()).isEqualTo(productId));

        assertThat(readMetrics.dbReadCount())
                .as("DB reads on cold-cache stampede with %d concurrent readers", concurrency)
                .isLessThanOrEqualTo(maxDbReadsOnStampede());
    }
}
