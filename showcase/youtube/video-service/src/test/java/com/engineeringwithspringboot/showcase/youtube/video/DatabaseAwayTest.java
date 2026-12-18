package com.engineeringwithspringboot.showcase.youtube.video;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.youtube.video.support.Postgres;
import com.engineeringwithspringboot.showcase.youtube.video.support.Redis;
import com.engineeringwithspringboot.showcase.youtube.video.support.WholeTest;
import java.sql.SQLException;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Postgres lets nobody in. What is playing plays on, positions are kept in Redis, and the rest says what is wrong. */
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext
class DatabaseAwayTest extends WholeTest {

    private static final Redis REDIS = Redis.own();

    @DynamicPropertySource
    static void ownStores(DynamicPropertyRegistry registry) throws SQLException {
        var database = Postgres.another("videos_away");
        registry.add("spring.datasource.url", () -> database);
        registry.add("spring.data.redis.port", REDIS::port);
    }

    @AfterAll
    static void stop() {
        REDIS.stop();
    }

    @Test
    void withoutPostgres(CapturedOutput output) {
        var clip = clips.ready("mara");
        var cold = clips.in("ready", "mara");
        assertThat(api.report("ines", clip, 1, 1, 10).status()).isEqualTo(200);

        Postgres.admin("ALTER DATABASE videos_away ALLOW_CONNECTIONS false",
                "SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = 'videos_away'");
        try {
            assertThat(api.clip("ines", clip).status()).isEqualTo(200);
            assertThat(api.clip("mara", clip).body().at("/processing/steps")).as("for its maker too").hasSize(5);
            assertThat(api.get("ines", "/api/clips/" + clip + "/watch").status()).isEqualTo(200);
            assertThat(api.report("ines", clip, 1, 2, 15).text("result")).isEqualTo("saved");
            assertThat(api.report("ines", clip, 1, 1, 15).text("result")).isEqualTo("late");

            isProblem(api.post("ines", "/api/clips/" + clip + "/viewings", null), 503, "database-unavailable");
            isProblem(api.clip("ines", cold), 503, "database-unavailable");
            isProblem(api.get("ines", "/api/shelf"), 503, "database-unavailable");
            isProblem(api.get("ines", "/api/positions"), 503, "database-unavailable");
            isProblem(api.get("mara", "/api/uploads"), 503, "database-unavailable");
            isProblem(api.start(clip), 503, "database-unavailable");
            await("the flusher to notice").atMost(Duration.ofSeconds(20))
                    .until(() -> output.getAll().contains("saving positions: the database is unavailable"));
            assertThat(REDIS.commands().ttl("position:" + clip + ":ines")).as("still not saved").isEqualTo(-1);
        } finally {
            Postgres.admin("ALTER DATABASE videos_away ALLOW_CONNECTIONS true");
        }

        await("Postgres to have the position").atMost(Duration.ofSeconds(30)).ignoreExceptions().until(() -> jdbc
                .sql("SELECT position FROM positions WHERE clip_id = ?").param(clip).query(Double.class).single() == 15);
        await("the log to say so").atMost(Duration.ofSeconds(30)).until(() -> output.getAll().contains("Postgres is back"));
        assertThat(output.getAll().split("saving positions: the database is unavailable", -1)).hasSize(2);
        assertThat(output.getAll().split("Postgres isn't answering", -1)).as("one line, for six refused requests").hasSize(2);
        assertThat(output.getAll()).doesNotContain("database-unavailable:", "Failed to validate connection");
        assertThat(api.post("ines", "/api/clips/" + clip + "/viewings", null).status()).isEqualTo(201);
    }
}
