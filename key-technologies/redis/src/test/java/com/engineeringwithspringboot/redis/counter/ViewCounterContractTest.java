package com.engineeringwithspringboot.redis.counter;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.redis.Race;
import com.engineeringwithspringboot.redis.RedisInfo;
import com.engineeringwithspringboot.redis.RedisIntegrationTest;
import io.lettuce.core.api.sync.RedisCommands;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@RedisIntegrationTest
public abstract class ViewCounterContractTest {

    static final int VIEWERS = 200;

    @Autowired Map<String, ViewCounter> strategies;
    @Autowired RedisCommands<String, String> redis;

    protected abstract String strategy();

    @BeforeEach
    void clean() {
        redis.flushall();
        redis.configResetstat();
    }

    @Test
    void everyViewIsCounted() throws Exception {
        Race.run(VIEWERS, viewer -> strategies.get(strategy()).view("42"));

        var stats = RedisInfo.read(redis, "commandstats");
        assertThat(Long.parseLong(redis.get(ViewCounter.key("42"))))
                .as("views after %d concurrent views; Redis executed %d SET and %d INCR commands (INFO commandstats)",
                        VIEWERS, stats.calls("set"), stats.calls("incr"))
                .isEqualTo(VIEWERS);
    }
}
