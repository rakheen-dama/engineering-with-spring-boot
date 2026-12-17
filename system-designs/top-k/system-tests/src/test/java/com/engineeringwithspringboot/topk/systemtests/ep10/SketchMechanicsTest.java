package com.engineeringwithspringboot.topk.systemtests.ep10;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.topk.systemtests.support.Infra;
import com.engineeringwithspringboot.topk.systemtests.support.Ranked;
import com.engineeringwithspringboot.topk.systemtests.support.Service;
import com.engineeringwithspringboot.topk.systemtests.support.SystemTest;
import com.engineeringwithspringboot.topk.systemtests.support.SystemUnderTest;
import com.engineeringwithspringboot.topk.systemtests.support.View;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.ScanArgs;
import io.lettuce.core.ScanIterator;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * Episode 10's sketches, beyond the error bound: ties keep the answer's order (most views, then the lower video id)
 * when the candidates are trimmed; views of long-gone hours don't make sketches for those hours (each is 160 KB here,
 * and nobody reads them), though they still count for all time; and every window's counters are 8 bytes, so they can
 * hold any total.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class SketchMechanicsTest extends SystemTest {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.COUNTER, "counter.mode", "cms")
                .set(Service.COUNTER, "counter.cms.error", 0.001)
                .set(Service.COUNTER, "counter.keep", 2)
                .set(Service.TOPK, "topk.reads", "on-demand");
    }

    @Override
    protected Instant start() {
        return Instant.parse("2026-12-01T10:10:00Z");
    }

    @Test
    @Order(1)
    void tiesAtTheCutKeepTheLowerVideoIds() {
        var at = Instant.parse("2026-12-01T09:30:00Z");
        send(List.of(new View("t-c", "u1", at), new View("t-a", "u2", at), new View("t-b", "u3", at)));
        counter.awaitApplied();
        assertThat(api.top("hour", 2)).extracting(Ranked::videoId).containsExactly("t-a", "t-b");
    }

    @Test
    @Order(2)
    void viewsOfLongGoneHoursMakeNoSketchesForThemButCountForAllTime() {
        var views = new ArrayList<View>();
        for (int h = 0; h < 200; h++) {
            views.add(new View("v-old", "u" + h, Instant.parse("2026-11-01T00:00:00Z").plus(Duration.ofHours(h))));
        }
        send(views);
        counter.awaitApplied();
        // SCAN, not KEYS (KEYS is @dangerous, refused to the service users), followed to the end of its cursor: one
        // page may hold only some of the matches.
        Set<String> hourSketches = redis(r -> {
            var keys = new HashSet<String>();
            ScanIterator.scan(r, ScanArgs.Builder.matches(system.sketchPrefix() + "cms:hour:*").limit(1_000))
                    .forEachRemaining(keys::add);
            return keys;
        });
        assertThat(hourSketches).as("hour sketches in Redis").hasSizeLessThanOrEqualTo(2);
        assertThat(api.top("all-time", 2)).contains(new Ranked("v-old", 200));
    }

    @Test
    @Order(3)
    void everyWindowsCountersAreEightBytes() {
        // Test 1's views made the 09:00 hour's sketch, and every test's views the all-time one.
        var hour = Instant.parse("2026-12-01T09:00:00Z").getEpochSecond();
        for (var key : List.of("cms:hour:" + hour, "cms:all-time:0")) {
            List<Object> info = redis(r -> r.eval("return redis.call('CMS.INFO', KEYS[1])", ScriptOutputType.MULTI,
                    system.sketchPrefix() + key));
            assertThat(info.get(info.indexOf("cell_size") + 1)).as("%s: CMS.INFO %s", key, info).isEqualTo(8L);
        }
    }

    private <T> T redis(Function<RedisCommands<String, String>, T> command) {
        var client = RedisClient.create(RedisURI.builder(RedisURI.create(Infra.redisUri()))
                .withAuthentication("counter", "counter".toCharArray()).build());
        try (var connection = client.connect()) {
            return command.apply(connection.sync());
        } finally {
            client.shutdown();
        }
    }
}
