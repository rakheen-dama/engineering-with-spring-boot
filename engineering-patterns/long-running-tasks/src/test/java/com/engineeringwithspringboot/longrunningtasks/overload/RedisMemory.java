package com.engineeringwithspringboot.longrunningtasks.overload;

import java.util.Properties;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;

/** Reads and sets Redis's memory limit, and reads how many commands Redis refused for lack of memory. */
final class RedisMemory {

    private final StringRedisTemplate redis;

    RedisMemory(StringRedisTemplate redis) {
        this.redis = redis;
    }

    long used() {
        return Long.parseLong(info("memory").getProperty("used_memory"));
    }

    /** Redis's policy stays {@code noeviction}: past the limit, writes fail instead of data disappearing. */
    void limitTo(long bytes) {
        redis.execute((RedisCallback<Void>) c -> {
            c.serverCommands().setConfig("maxmemory", Long.toString(bytes));
            return null;
        });
    }

    void unlimited() {
        limitTo(0);
    }

    /** {@code INFO errorstats}: {@code errorstat_OOM:count=N}. */
    long oomErrors() {
        String stat = info("errorstats").getProperty("errorstat_OOM");
        return stat == null ? 0 : Long.parseLong(stat.substring(stat.indexOf('=') + 1).split(",")[0]);
    }

    private Properties info(String section) {
        return redis.execute((RedisCallback<Properties>) (RedisConnection c) -> c.serverCommands().info(section));
    }
}
