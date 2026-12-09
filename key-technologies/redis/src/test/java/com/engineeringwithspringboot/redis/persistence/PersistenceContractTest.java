package com.engineeringwithspringboot.redis.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.redis.RedisInfo;
import com.engineeringwithspringboot.redis.RedisIntegrationTest;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@RedisIntegrationTest
public abstract class PersistenceContractTest {

    /** Under 10,000, so the default "60 s with 10,000 changes" snapshot rule does not fire during the test. */
    static final int ORDERS = 1_000;

    @Autowired Map<String, Persistence> strategies;

    protected abstract String strategy();

    @Test
    void everyAcknowledgedWriteSurvivesKill9() {
        try (var server = new KillableRedis(strategies.get(strategy()).serverArgs()).start()) {
            for (int i = 0; i < ORDERS; i++) {
                assertThat(server.redis().set("order:" + i, "paid")).isEqualTo("OK"); // acknowledged
            }
            var before = RedisInfo.read(server.redis(), "persistence");

            server.killAndRestart();

            assertThat(server.redis().dbsize())
                    .as("keys after kill -9 and restart, out of %d acknowledged (before the kill: aof_enabled=%s, "
                                    + "rdb_changes_since_last_save=%s, rdb_last_save_time=%s)",
                            ORDERS, before.get("aof_enabled"), before.get("rdb_changes_since_last_save"),
                            before.get("rdb_last_save_time"))
                    .isEqualTo(ORDERS);
        }
    }
}
