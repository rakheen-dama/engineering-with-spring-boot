package com.engineeringwithspringboot.showcase.youtube.video.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.youtube.video.redis.RedisGate;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The service with everything it needs: real Postgres, Redis and storage. Each test makes clips of its own. */
public abstract class WholeTest extends VideoTest {

    @DynamicPropertySource
    static void surroundings(DynamicPropertyRegistry registry) {
        registry.add("REDIS_PORT", () -> Redis.shared().port());
        registry.add("STORAGE_URL", StorageServer::url);
        registry.add("VIDEO_STORAGE_SECRET", () -> StorageServer.SECRET);
        registry.add("UPLOAD_BASE_URL", StorageServer::door);
        registry.add("WATCH_BASE_URL", StorageServer::edge);
        registry.add("EDGE_SECRET", () -> StorageServer.EDGE_SECRET);
    }

    @Autowired
    protected JdbcClient jdbc;
    @Autowired
    protected RedisGate gate;
    @LocalServerPort
    protected int port;
    protected Api api;
    protected TestClips clips;

    @BeforeEach
    void connect() {
        api = new Api(port);
        clips = new TestClips(jdbc, api);
        awaitRedis();
    }

    protected void awaitRedis() {
        await("Redis in use").atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(20)).until(gate::isOpen);
    }

    protected Redis redis() {
        return Redis.shared();
    }

    protected String status(UUID clip) {
        return jdbc.sql("SELECT status FROM clips WHERE id = ?").param(clip).query(String.class).optional().orElse("gone");
    }

    protected int version(UUID clip) {
        return jdbc.sql("SELECT version FROM clips WHERE id = ?").param(clip).query(Integer.class).single();
    }

    protected long count(String sql, Object... parameters) {
        return jdbc.sql(sql).params(parameters).query(Long.class).single();
    }

    protected static void isProblem(Api.Reply reply, int status, String code) {
        assertThat(reply.status()).as("%s", reply.body()).isEqualTo(status);
        assertThat(reply.code()).isEqualTo(code);
        assertThat(reply.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
        if (status == 503) {
            assertThat(reply.headers().firstValue("Retry-After")).isPresent();
        }
    }
}
