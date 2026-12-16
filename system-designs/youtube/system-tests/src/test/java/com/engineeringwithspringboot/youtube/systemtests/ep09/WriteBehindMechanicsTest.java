package com.engineeringwithspringboot.youtube.systemtests.ep09;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.youtube.systemtests.support.Infra;
import com.engineeringwithspringboot.youtube.systemtests.support.Service;
import com.engineeringwithspringboot.youtube.systemtests.support.SystemTest;
import com.engineeringwithspringboot.youtube.systemtests.support.SystemUnderTest;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.sync.RedisCommands;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/**
 * The write-behind store's own guarantees, set up in Redis directly: a flusher that died mid-flush loses no position
 * (its in-flight marks are flushed by the next flush), and only a position Postgres already has can expire (or be
 * evicted, with compose.yaml's volatile-lru).
 */
class WriteBehindMechanicsTest extends SystemTest {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.VIDEO, "video.progress.store", "write-behind")
                .set(Service.VIDEO, "video.progress.flush-every", "500ms");
    }

    @Test
    void aFlusherThatDiedLeavesItsMarksToTheNextFlush() throws Exception {
        var video = UUID.randomUUID();
        var viewer = "viewer-" + UUID.randomUUID().toString().substring(0, 8);
        var prefix = system.redisPrefix();
        // What a flusher killed after taking its marks leaves behind: the position, its mark in flight, none dirty.
        redis(r -> {
            r.hset(prefix + "progress:" + video + ":" + viewer, Map.of("session", "7", "seq", "3", "position", "42.0"));
            return r.sadd(prefix + "progress:inflight", video + ":" + viewer);
        });

        await().atMost(Duration.ofSeconds(10)).until(() -> position(video, viewer) == 42.0);
    }

    @Test
    void onlyAPositionPostgresHasCanExpire() {
        var video = UUID.randomUUID();
        var viewer = "viewer-" + UUID.randomUUID().toString().substring(0, 8);
        var key = system.redisPrefix() + "progress:" + video + ":" + viewer;
        long session = api.startViewing(viewer, video).get("session").asLong();

        api.report(viewer, video, session, 1, 10.0);
        long before = redis(r -> r.ttl(key));
        await().atMost(Duration.ofSeconds(10)).until(() -> position(video, viewer) == 10.0);
        await().atMost(Duration.ofSeconds(5)).until(() -> redis(r -> r.ttl(key)) > 0);

        assertThat(before).as("TTL of a position not yet flushed (-1: none)").isEqualTo(-1);
    }

    private double position(UUID video, String viewer) throws java.sql.SQLException {
        try (var connection = system.connectVideos();
             var statement = connection.prepareStatement(
                     "SELECT position_seconds FROM watch_progress WHERE video_id = ? AND viewer_id = ?")) {
            statement.setObject(1, video);
            statement.setString(2, viewer);
            try (var rs = statement.executeQuery()) {
                return rs.next() ? rs.getDouble(1) : -1;
            }
        }
    }

    private static <T> T redis(Function<RedisCommands<String, String>, T> command) {
        var client = RedisClient.create(Infra.redis());
        try (var connection = client.connect()) {
            return command.apply(connection.sync());
        } finally {
            client.shutdown();
        }
    }
}
