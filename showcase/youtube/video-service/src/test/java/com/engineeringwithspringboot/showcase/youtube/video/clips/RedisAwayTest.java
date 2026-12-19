package com.engineeringwithspringboot.showcase.youtube.video.clips;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.youtube.video.support.Contract;
import com.engineeringwithspringboot.showcase.youtube.video.support.Redis;
import com.engineeringwithspringboot.showcase.youtube.video.support.TestClips;
import com.engineeringwithspringboot.showcase.youtube.video.support.WholeTest;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Gap 15: Redis is killed, or stands still. Clips and the last saved positions come from Postgres, and it is said. */
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext
class RedisAwayTest extends WholeTest {

    private static final Redis REDIS = Redis.own();

    @DynamicPropertySource
    static void ownRedis(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.port", REDIS::port);
    }

    @AfterAll
    static void stop() {
        REDIS.stop();
    }

    @Test
    void killedAndStartedAgainEmpty(CapturedOutput output) {
        var clip = clips.ready("mara");
        assertThat(api.report("ines", clip, 1, 1, 40).text("result")).isEqualTo("saved");
        awaitInPostgres(clip, 40);

        REDIS.kill();
        try {
            withoutRedis(clip);
        } finally {
            REDIS.start();
        }

        awaitRedis();
        assertThat(api.report("ines", clip, 1, 1, 10).text("result")).as("a late one still can't win").isEqualTo("late");
        assertThat(api.report("ines", clip, 1, 2, 50).text("result")).isEqualTo("saved");
        assertThat(api.post("ines", "/api/clips/" + clip + "/viewings", null).body().required("startAt").asDouble()).isEqualTo(50);
        assertThat(output.getAll().split("Redis isn't answering \\(", -1)).as("one line when it goes").hasSize(2);
        assertThat(output.getAll().split("Redis is back", -1)).as("one when it is back").hasSize(2);
        assertThat(output.getAll()).doesNotContain(Redis.PASSWORD);
    }

    /** What it still has when it goes on may be old: clips changed in the meantime. */
    @Test
    void standingStillAndGoingOnWithWhatItHad() {
        var clip = clips.in("uploaded", "mara");
        api.start(clip);
        assertThat(api.clip("mara", clip).facts()).contains("details-from-cache");
        var watched = clips.ready("mara");
        assertThat(api.report("ines", watched, 1, 1, 40).status()).isEqualTo(200);
        awaitInPostgres(watched, 40);

        REDIS.pause();
        try {
            withoutRedis(watched);
            assertThat(api.published(clip, TestClips.published(90)).status()).isEqualTo(204);
            assertThat(api.clip("ines", clip).status()).isEqualTo(200);
        } finally {
            REDIS.goOn();
        }

        awaitRedis();
        assertThat(api.clip("ines", clip).status()).as("not the copy from before").isEqualTo(200);
        assertThat(api.clip("mara", clip).text("status")).isEqualTo("ready");
    }

    private void withoutRedis(UUID clip) {
        api.clip("ines", clip);                                          // may be the one that notices
        long started = System.nanoTime();
        var shown = api.clip("ines", clip);
        Contract.fits("get", "/api/clips/{id}", shown);
        assertThat(shown.fact("details-from-postgres")).isEqualTo("clip details from Postgres: Redis isn't answering");
        for (int order = 2; order < 12; order++) {
            var refused = api.report("ines", clip, 1, order, 45);
            isProblem(refused, 503, "positions-unavailable");
            Contract.fits("put", "/api/clips/{id}/position", refused);
        }
        var viewing = api.post("ines", "/api/clips/" + clip + "/viewings", null);
        assertThat(viewing.status()).isEqualTo(201);
        assertThat(viewing.body().required("startAt").asDouble()).isEqualTo(40);
        assertThat(viewing.fact("position-from-postgres")).isEqualTo("position from Postgres: Redis isn't answering");
        var positions = api.get("ines", "/api/positions");
        assertThat(positions.facts()).containsExactly("position-from-postgres");
        assertThat(positions.body().at("/items/0/clip/id").asString()).isEqualTo(clip.toString());
        assertThat(api.get("ines", "/api/clips/" + clip + "/watch").status()).isEqualTo(200);
        // 14 requests. If each had waited for Redis (500 ms), it would have been 7 s and more.
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
    }

    private void awaitInPostgres(UUID clip, double position) {
        await().atMost(Duration.ofSeconds(15)).until(() -> jdbc.sql("SELECT position FROM positions WHERE clip_id = ?")
                .param(clip).query(Double.class).optional().orElse(-1.0) == position);
    }
}
