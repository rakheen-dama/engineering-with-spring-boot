package com.engineeringwithspringboot.showcase.topk.toptitles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.topk.toptitles.support.Redis;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.sync.RedisCommands;
import java.util.LinkedHashMap;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

/** What the user {@code titles} may do, as compose.yaml sets it up. */
class RedisRightsTest {

    private static final RedisClient CLIENT = Redis.shared().as("titles", Redis.PASSWORD);
    private static final RedisCommands<String, String> TITLES = CLIENT.connect().sync();

    @AfterAll
    static void close() {
        CLIENT.shutdown();
    }

    @Test
    void itsOwnKeysAlsoFromAScript() {
        assertThat(TITLES.set("top:proof", "1")).isEqualTo("OK");
        assertThat(TITLES.<String>eval("return redis.call('GET', KEYS[1])", io.lettuce.core.ScriptOutputType.VALUE, "top:proof")).isEqualTo("1");
    }

    @Test
    void nothingElse() {
        var refused = new LinkedHashMap<String, ThrowingCallable>();
        refused.put("SET other:proof", () -> TITLES.set("other:proof", "1"));
        refused.put("GET other:proof", () -> TITLES.get("other:proof"));
        refused.put("FLUSHALL", TITLES::flushall);
        refused.put("FLUSHDB", TITLES::flushdb);
        refused.put("KEYS", () -> TITLES.keys("*"));
        refused.put("CONFIG GET", () -> TITLES.configGet("*"));
        refused.put("ACL LIST", TITLES::aclList);
        refused.forEach((command, call) -> assertThatThrownBy(call).as(command).hasMessageContaining("NOPERM"));
    }

    @Test
    void nobodyElse() {
        for (var user : new String[] {"default", "titles"}) {
            try (var stranger = Redis.shared().as(user, "another-password")) {
                assertThatThrownBy(stranger::connect).as(user).hasStackTraceContaining("WRONGPASS");
            }
        }
    }
}
