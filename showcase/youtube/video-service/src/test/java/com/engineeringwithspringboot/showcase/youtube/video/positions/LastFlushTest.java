package com.engineeringwithspringboot.showcase.youtube.video.positions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.youtube.video.VideoApplication;
import com.engineeringwithspringboot.showcase.youtube.video.redis.RedisGate;
import com.engineeringwithspringboot.showcase.youtube.video.support.Api;
import com.engineeringwithspringboot.showcase.youtube.video.support.Postgres;
import com.engineeringwithspringboot.showcase.youtube.video.support.Redis;
import com.engineeringwithspringboot.showcase.youtube.video.support.TestClips;
import com.engineeringwithspringboot.showcase.youtube.video.support.Together;
import com.engineeringwithspringboot.showcase.youtube.video.support.VideoTest;
import com.engineeringwithspringboot.showcase.youtube.video.support.Wire;
import java.net.URI;
import java.sql.SQLException;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;

/** The service is told to stop ({@code run.sh down}, a new release). Redis may go next, and with it what only Redis has. */
class LastFlushTest {

    /** Of the 30 s that Docker gives it. */
    private static final Duration SOON = Duration.ofSeconds(9);
    private static Redis redis;
    private static Wire wire;
    private static String database;
    private static JdbcClient jdbc;

    private ConfigurableApplicationContext service;
    private Api api;
    private UUID clip;

    @BeforeAll
    static void ownStores() throws Exception {
        redis = Redis.own();
        database = Postgres.another("videos_stopped");
        var server = URI.create(database.substring("jdbc:".length()));
        wire = new Wire(server.getHost(), server.getPort());
        jdbc = JdbcClient.create(new DriverManagerDataSource(database, "videos", Postgres.PASSWORD));
    }

    @AfterAll
    static void stopStores() throws Exception {
        wire.close();
        redis.stop();
    }

    /** One that flushes only when it stops: the job could come first otherwise, and prove nothing. */
    @BeforeEach
    void start() {
        service = new SpringApplicationBuilder(VideoApplication.class).run("--spring.config.name=" + VideoApplication.CONFIG_NAME,
                "--server.port=0", "--management.server.port=0", "--LOG_FORMAT=", "--management.tracing.export.enabled=false",
                "--VIDEO_DB_URL=" + database.replaceFirst("//[^/]+/", "//127.0.0.1:" + wire.port() + "/"),
                "--VIDEO_DB_PASSWORD=" + Postgres.PASSWORD, "--REDIS_PORT=" + redis.port(), "--REDIS_PASSWORD=" + Redis.PASSWORD,
                "--STORAGE_URL=http://127.0.0.1:9", "--VIDEO_STORAGE_SECRET=nobody-asks-storage", "--EDGE_SECRET=test-edge-secret",
                "--GATEWAY_TO_VIDEO_TOKEN=" + VideoTest.GATEWAY,
                "--PROCESSING_TO_VIDEO_TOKEN=" + VideoTest.PROCESSING,
                "--spring.datasource.hikari.connection-init-sql=SET lock_timeout = '20s'");        // a request is held by a lock
        service.getBean(ScheduledAnnotationBeanPostProcessor.class)
                .postProcessBeforeDestruction(service.getBean(Flusher.class), "flusher");
        await().atMost(Duration.ofSeconds(20)).until(() -> service.getBean(RedisGate.class).isOpen());
        api = new Api(Integer.parseInt(service.getEnvironment().getProperty("local.server.port")));
        clip = new TestClips(jdbc, api).ready("mara");
    }

    @AfterEach
    void close() {
        service.close();
    }

    @Test
    void aPositionReportedJustBeforeIsInPostgres() {
        assertThat(api.report("ines", clip, 1, 1, 14.8).text("result")).isEqualTo("saved");
        assertThat(api.report("ines", clip, 1, 2, 23).text("result")).isEqualTo("saved");

        stopsSoon();

        assertThat(saved()).isEqualTo(23);
        assertThat(redis.commands().zcard("positions:unsaved")).isZero();
    }

    /** The web server finishes it first, and it counts too. */
    @Test
    void soIsOneWhoseReportWasStillUnderWay() throws SQLException {
        try (var admin = Postgres.as("postgres", "postgres", "videos_stopped"); var statement = admin.createStatement()) {
            admin.setAutoCommit(false);
            statement.execute("LOCK TABLE positions IN ACCESS EXCLUSIVE MODE");     // a first report asks Postgres
            var report = Together.start(1, i -> api.report("ines", clip, 1, 1, 31));
            await("the report at the lock").atMost(Duration.ofSeconds(10)).until(() -> jdbc.sql("SELECT count(*) FROM pg_locks l"
                    + " JOIN pg_database d ON d.oid = l.database WHERE d.datname = 'videos_stopped' AND NOT l.granted")
                    .query(Integer.class).single() == 1);

            var stopping = Together.start(1, i -> {
                service.close();
                return i;
            });
            await("the service to be stopping").atMost(Duration.ofSeconds(10)).until(service::isClosed);
            admin.rollback();

            assertThat(Together.results(report).getFirst().text("result")).isEqualTo("saved");
            Together.results(stopping);
        }
        assertThat(saved()).isEqualTo(31);
    }

    @Test
    void redisStandsStill() {
        api.report("ines", clip, 1, 1, 23);
        redis.pause();
        try {
            stopsSoon();
        } finally {
            redis.goOn();
        }
    }

    @Test
    void redisIsGone() {
        api.report("ines", clip, 1, 1, 23);
        redis.kill();
        try {
            stopsSoon();
        } finally {
            redis.start();
        }
    }

    @Test
    void postgresLetsNobodyIn() {
        api.report("ines", clip, 1, 1, 23);
        Postgres.admin("ALTER DATABASE videos_stopped ALLOW_CONNECTIONS false",
                "SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = 'videos_stopped'");
        try {
            stopsSoon();
        } finally {
            Postgres.admin("ALTER DATABASE videos_stopped ALLOW_CONNECTIONS true");
        }
        assertThat(redis.commands().hget("position:" + clip + ":ines", "position")).as("Redis still has it").isEqualTo("23.0");
    }

    @Test
    void postgresStandsStill() throws Exception {
        api.report("ines", clip, 1, 1, 23);
        wire.freeze();
        try {
            stopsSoon();
        } finally {
            wire.close();
            var server = URI.create(database.substring("jdbc:".length()));
            wire = new Wire(server.getHost(), server.getPort());
        }
        assertThat(redis.commands().hget("position:" + clip + ":ines", "position")).as("Redis still has it").isEqualTo("23.0");
    }

    private void stopsSoon() {
        long started = System.nanoTime();
        service.close();
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(SOON);
        assertThat(service.isActive()).isFalse();
    }

    private double saved() {
        return jdbc.sql("SELECT position FROM positions WHERE clip_id = ? AND person = 'ines'").param(clip)
                .query(Double.class).optional().orElse(-1.0);
    }
}
