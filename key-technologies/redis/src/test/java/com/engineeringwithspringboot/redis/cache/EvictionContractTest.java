package com.engineeringwithspringboot.redis.cache;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.redis.RedisInfo;
import com.engineeringwithspringboot.redis.RedisIntegrationTest;
import io.lettuce.core.RedisCommandExecutionException;
import io.lettuce.core.api.sync.RedisCommands;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Fills a cache to twice its memory: {@code maxmemory} is set to what Redis uses now plus 2 MB, and the
 * test writes about 5 MB of 1 KB product entries, each with a TTL.
 */
@RedisIntegrationTest
public abstract class EvictionContractTest {

    static final int ENTRIES = 5_000;
    static final String ONE_KB = "x".repeat(1024);

    @Autowired Map<String, EvictionPolicy> strategies;
    @Autowired ProductCache cache;
    @Autowired RedisCommands<String, String> redis;

    protected abstract String strategy();

    @BeforeEach
    void smallCache() {
        redis.flushall();
        redis.configResetstat();
        long used = RedisInfo.read(redis, "memory").number("used_memory");
        redis.configSet("maxmemory", Long.toString(used + 2 * 1024 * 1024));
        strategies.get(strategy()).applyTo(redis);
    }

    @AfterEach
    void restore() {
        redis.configSet("maxmemory", "0");
        redis.configSet("maxmemory-policy", "noeviction");
        redis.flushall();
    }

    @Test
    void theCacheKeepsAcceptingWritesWhenFull() {
        int refused = 0;
        String firstRefusal = null;
        for (int i = 0; i < ENTRIES; i++) {
            try {
                cache.put(Integer.toString(i), ONE_KB);
            } catch (RedisCommandExecutionException e) {
                refused++;
                if (firstRefusal == null) firstRefusal = e.getMessage();
            }
        }

        var errors = RedisInfo.read(redis, "errorstats");
        var stats = RedisInfo.read(redis, "stats");
        assertThat(refused)
                .as("cache writes refused out of %d (first: %s); errorstat_OOM=%d, evicted_keys=%d",
                        ENTRIES, firstRefusal, errors.errors("OOM"), stats.number("evicted_keys"))
                .isZero();
        assertThat(stats.number("evicted_keys")).as("evicted_keys: Redis made room by evicting").isPositive();
        assertThat(cache.get(Integer.toString(ENTRIES - 1))).as("the newest entry").isPresent();
    }
}
