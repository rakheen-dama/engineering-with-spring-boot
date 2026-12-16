package com.engineeringwithspringboot.youtube.systemtests.ep09;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.youtube.systemtests.support.Infra;
import com.engineeringwithspringboot.youtube.systemtests.support.Service;
import com.engineeringwithspringboot.youtube.systemtests.support.Stats;
import com.engineeringwithspringboot.youtube.systemtests.support.SystemTest;
import com.engineeringwithspringboot.youtube.systemtests.support.SystemUnderTest;
import io.lettuce.core.RedisClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

/**
 * Episode 9's contract on writes: a player reports its position every few seconds for as long as its viewer watches,
 * and Postgres needs only the latest. Fifty viewers send 120 reports each at once (ten minutes of watching at one
 * report every 5 s, sent as fast as they go): Postgres writes at most one row per viewer per flush that wrote, and ends
 * with every viewer's last position. And losing Redis after a flush loses nothing that was flushed.
 */
public abstract class ProgressStoreContract extends SystemTest {

    static final int VIEWERS = 50;
    static final int REPORTS = 120;

    protected abstract String store();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.VIDEO, "video.progress.store", store())
                .set(Service.VIDEO, "video.progress.order", "session-sequence")
                .set(Service.VIDEO, "video.progress.flush-every", "500ms");
    }

    @Test
    void postgresWritesTheLatestPositionNotEveryReport() throws Exception {
        var video = UUID.randomUUID();
        var viewers = new ArrayList<String>();
        for (int v = 0; v < VIEWERS; v++) {
            viewers.add("viewer-" + UUID.randomUUID().toString().substring(0, 8));
        }
        long writesBefore = Stats.of(system).get("progressWrites").asLong();
        long flushesBefore = Stats.of(system).get("progressFlushes").asLong();

        var start = new CountDownLatch(1);
        try (var players = Executors.newVirtualThreadPerTaskExecutor()) {
            var done = new ArrayList<java.util.concurrent.Future<?>>();
            for (var viewer : viewers) {
                done.add(players.submit(() -> {
                    start.await();
                    long session = api.startViewing(viewer, video).get("session").asLong();
                    for (int seq = 1; seq <= REPORTS; seq++) {
                        api.report(viewer, video, session, seq, seq * 5.0);
                    }
                    return null;
                }));
            }
            start.countDown();
            for (var future : done) {
                future.get();
            }
        }

        // Postgres ends with each viewer's last position (read directly: 120 reports x 5 s = 600 s).
        await().atMost(Duration.ofSeconds(20)).until(() -> lastPositions(video, viewers).stream()
                .allMatch(position -> position == REPORTS * 5.0));
        long writes = Stats.of(system).get("progressWrites").asLong() - writesBefore;
        long flushes = Stats.of(system).get("progressFlushes").asLong() - flushesBefore;
        System.out.printf("%s: %d reports, %d Postgres writes, %d flushes%n", store(), VIEWERS * REPORTS, writes,
                flushes);
        assertThat(writes).as("Postgres rows written for %d reports from %d viewers, over %d flushes",
                VIEWERS * REPORTS, VIEWERS, flushes).isLessThanOrEqualTo((long) VIEWERS * flushes);
    }

    @Test
    void losingRedisAfterAFlushLosesNothingFlushed() {
        var video = UUID.randomUUID();
        var viewer = "viewer-" + UUID.randomUUID().toString().substring(0, 8);
        long session = api.startViewing(viewer, video).get("session").asLong();
        for (int seq = 1; seq <= 12; seq++) {
            api.report(viewer, video, session, seq, seq * 5.0);
        }
        await().atMost(Duration.ofSeconds(10)).until(() -> lastPositions(video, List.of(viewer)).equals(List.of(60.0)));

        deleteRedisKeys(system.redisPrefix() + "progress:*");   // Redis restarted with nothing on disk

        assertThat(api.resumeAt(viewer, video)).as("where the viewer resumes after Redis lost its keys").isEqualTo(60.0);
    }

    private List<Double> lastPositions(UUID video, List<String> viewers) throws java.sql.SQLException {
        try (var connection = system.connectVideos();
             var statement = connection.prepareStatement(
                     "SELECT position_seconds FROM watch_progress WHERE video_id = ? AND viewer_id = ?")) {
            var positions = new ArrayList<Double>();
            for (var viewer : viewers) {
                statement.setObject(1, video);
                statement.setString(2, viewer);
                try (var rs = statement.executeQuery()) {
                    positions.add(rs.next() ? rs.getDouble(1) : -1);
                }
            }
            return positions;
        }
    }

    private static void deleteRedisKeys(String pattern) {
        var client = RedisClient.create(Infra.redis());
        try (var connection = client.connect()) {
            var keys = connection.sync().keys(pattern);
            if (!keys.isEmpty()) {
                connection.sync().del(keys.toArray(String[]::new));
            }
        } finally {
            client.shutdown();
        }
    }
}
