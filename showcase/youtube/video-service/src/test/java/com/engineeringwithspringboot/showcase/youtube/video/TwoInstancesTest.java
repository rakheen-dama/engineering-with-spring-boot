package com.engineeringwithspringboot.showcase.youtube.video;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.youtube.video.redis.RedisGate;
import com.engineeringwithspringboot.showcase.youtube.video.support.Api;
import com.engineeringwithspringboot.showcase.youtube.video.support.TestClips;
import com.engineeringwithspringboot.showcase.youtube.video.support.Together;
import com.engineeringwithspringboot.showcase.youtube.video.support.WholeTest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.core.env.ConfigurableEnvironment;

/** A second instance on the same stores, with its own jobs. Whom a request reaches makes no difference. */
class TwoInstancesTest extends WholeTest {

    @Autowired
    ConfigurableEnvironment environment;

    @Test
    void oneServiceInTwoProcesses() {
        var same = new String[] {"VIDEO_DB_URL", "VIDEO_DB_PASSWORD", "REDIS_PORT", "REDIS_PASSWORD", "STORAGE_URL",
                "VIDEO_STORAGE_SECRET", "UPLOAD_BASE_URL", "WATCH_BASE_URL", "EDGE_SECRET", "GATEWAY_TO_VIDEO_TOKEN",
                "PROCESSING_TO_VIDEO_TOKEN"};
        var arguments = new ArrayList<>(List.of("--spring.config.name=" + VideoApplication.CONFIG_NAME,
                "--server.port=0", "--management.server.port=0", "--LOG_FORMAT=", "--management.tracing.export.enabled=false"));
        for (var name : same) {
            arguments.add("--" + name + "=" + environment.getProperty(name));
        }
        try (var second = new SpringApplicationBuilder(VideoApplication.class).run(arguments.toArray(String[]::new))) {
            await().atMost(Duration.ofSeconds(20)).until(() -> second.getBean(RedisGate.class).isOpen());
            var other = new Api(Integer.parseInt(second.getEnvironment().getProperty("local.server.port")));

            for (int round = 0; round < 3; round++) {
                var clip = clips.in("uploaded", "mara");
                assertThat(Together.run(8, i -> (i % 2 == 0 ? api : other).start(clip)))
                        .allMatch(a -> a.body().required("start").asBoolean());
                assertThat(version(clip)).isEqualTo(6);
                assertThat(other.clip("mara", clip).text("status")).isEqualTo("processing");
                assertThat(api.published(clip, TestClips.published(90)).status()).isEqualTo(204);
                assertThat(other.clip("ines", clip).facts()).as("from Redis, where the first one put it")
                        .containsExactly("details-from-cache");

                Together.run(20, i -> (i % 2 == 0 ? api : other).report("ines", clip, 1, i + 1, i));
                assertThat(api.report("ines", clip, 1, 20, 5).text("result")).isEqualTo("late");
                await("a flush of either").atMost(Duration.ofSeconds(15)).until(() -> jdbc
                        .sql("SELECT position FROM positions WHERE clip_id = ?").param(clip).query(Double.class).optional()
                        .orElse(-1.0) == 19);
            }
        }
    }
}
