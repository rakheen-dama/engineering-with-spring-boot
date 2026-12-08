package com.engineeringwithspringboot.redis.cluster;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.redis.Race;
import com.engineeringwithspringboot.redis.RedisIntegrationTest;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Three primaries; an even spread would give each a third of the reads. */
@RedisIntegrationTest
public abstract class HotKeyContractTest {

    static final int READS = 3_000;
    static final double MAX_SHARE = 0.6;

    @Autowired Map<String, ProductReads> strategies;
    @Autowired ClusterNodes nodes;

    protected abstract String strategy();

    @BeforeEach
    void hotProduct() {
        nodes.flushAll();
        strategies.get(strategy()).save("42", "{\"name\":\"Lamp\"}");
        nodes.resetStats();
    }

    @Test
    void noNodeServesMostOfTheReads() throws Exception {
        Race.run(100, reader -> {
            for (int i = 0; i < READS / 100; i++) strategies.get(strategy()).read("42");
        });

        var gets = nodes.calls("get");
        long busiest = gets.values().stream().mapToLong(Long::longValue).max().orElseThrow();
        assertThat(busiest / (double) READS)
                .as("busiest node's share of %d GETs of product 42; GETs per node (INFO commandstats): %s", READS, gets)
                .isLessThanOrEqualTo(MAX_SHARE);
    }
}
