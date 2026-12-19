package com.engineeringwithspringboot.showcase.youtube.video.positions;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.youtube.video.support.Redis;
import com.engineeringwithspringboot.showcase.youtube.video.support.WholeTest;
import io.lettuce.core.RedisCommandExecutionException;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Redis's memory is full of things it may not throw away. Saving the positions in Postgres must still work: it makes room. */
@DirtiesContext
class RedisFullTest extends WholeTest {

    private static final Redis REDIS = Redis.small();

    @DynamicPropertySource
    static void ownRedis(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.port", REDIS::port);
    }

    @AfterAll
    static void stop() {
        REDIS.stop();
    }

    @Autowired
    Flusher flusher;
    @Autowired
    ScheduledAnnotationBeanPostProcessor scheduling;

    @Test
    void itRefusesNewPositionsAndLetsTheOldOnesBeSaved() {
        scheduling.postProcessBeforeDestruction(flusher, "flusher");
        var clip = clips.ready("mara");
        assertThat(api.report("ines", clip, 1, 1, 10).status()).isEqualTo(200);
        fill();
        assertThat(REDIS.commands().exists("clip:" + clip)).as("every copy of a clip went first, so none can get old").isZero();

        isProblem(api.report("ines", clip, 1, 2, 15), 503, "positions-unavailable");
        assertThat(gate.isOpen()).as("it answers, so it is still asked").isTrue();
        assertThat(api.post("ines", "/api/clips/" + clip + "/viewings", null).fact("position-from-redis")).isNotNull();

        flusher.flush();

        assertThat(jdbc.sql("SELECT position FROM positions WHERE clip_id = ?").param(clip).query(Double.class).single())
                .isEqualTo(10);
        assertThat(REDIS.commands().ttl("position:" + clip + ":ines")).as("has a TTL now, or was thrown away for room").isNotEqualTo(-1);
        assertThat(REDIS.commands().zcard("positions:unsaved")).isZero();
    }

    /** To the brim: large things first, then ever smaller ones. */
    private static void fill() {
        for (int size = 10_000; size > 0; size /= 10) {
            var value = "x".repeat(size);
            try {
                while (true) {
                    REDIS.commands().set("ballast:" + UUID.randomUUID(), value);
                }
            } catch (RedisCommandExecutionException full) {
                assertThat(full).hasMessageStartingWith("OOM");
            }
        }
    }
}
