package com.engineeringwithspringboot.youtube.systemtests.support;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.testcontainers.Testcontainers;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * The design's infrastructure, started once per test JVM, with compose.yaml's images: Postgres (the compose
 * project's init script makes video-service's user), Redis, RustFS (its bucket events go to {@link StorageEvents}),
 * the edge cache in front of RustFS, and a Temporal dev server. Each {@link SystemUnderTest} gets its own database,
 * bucket, Redis key prefix and task queue on them.
 */
public final class Infra {

    public static final String EDGE_SECRET = "test-edge-secret";

    static final Network NETWORK = Network.newNetwork();

    /** Started before RustFS, which needs its address. */
    public static final StorageEvents EVENTS = new StorageEvents();

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine")
            .withDatabaseName("postgres").withUsername("postgres").withPassword("postgres")
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../postgres/init.sql")),
                    "/docker-entrypoint-initdb.d/init.sql")
            .withCommand("postgres", "-c", "max_connections=200");

    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8.12.1-alpine")
            .withExposedPorts(6379)
            .withCommand("redis-server", "--save", "", "--appendonly", "no")
            .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*", 1));

    static final GenericContainer<?> RUSTFS;

    static final GenericContainer<?> EDGE;

    static final GenericContainer<?> TEMPORAL = new GenericContainer<>("temporalio/temporal:1.10.1")
            .withCommand("server", "start-dev", "--ip", "0.0.0.0", "--headless")
            .withExposedPorts(7233)
            .waitingFor(Wait.forLogMessage(".*Temporal Server:.*", 1));

    static {
        // host.testcontainers.internal:<port> inside the containers reaches the relay on this machine.
        Testcontainers.exposeHostPorts(EVENTS.port());
        var relay = "http://host.testcontainers.internal:" + EVENTS.port();
        RUSTFS = new GenericContainer<>("rustfs/rustfs:1.0.7")
                .withNetwork(NETWORK).withNetworkAliases("rustfs")
                .withExposedPorts(9000)
                .withEnv("RUSTFS_ACCESS_KEY", "rustfsadmin").withEnv("RUSTFS_SECRET_KEY", "rustfsadmin")
                .withEnv("RUSTFS_CONSOLE_ENABLE", "false")
                .withEnv("RUSTFS_NOTIFY_ENABLE", "true")
                .withEnv("RUSTFS_NOTIFY_WEBHOOK_ENABLE_TESTS", "on")
                .withEnv("RUSTFS_NOTIFY_WEBHOOK_ENDPOINT_TESTS", relay + "/storage-events")
                .withEnv("RUSTFS_NOTIFY_WEBHOOK_AUTH_TOKEN_TESTS", StorageEvents.TOKEN)
                .withEnv("RUSTFS_OUTBOUND_ALLOW_ORIGINS", relay)
                .withAccessToHost(true)
                .waitingFor(Wait.forHttp("/health/ready").forPort(9000).forStatusCode(200));
        EDGE = new GenericContainer<>("nginx:1.30.9-alpine")
                .withNetwork(NETWORK)
                .withExposedPorts(80)
                .withEnv("ORIGIN", "rustfs:9000")
                .withEnv("EDGE_SECRET", EDGE_SECRET)
                .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../edge/default.conf.template")),
                        "/etc/nginx/templates/default.conf.template")
                .dependsOn(RUSTFS)
                .waitingFor(Wait.forListeningPort());
        Startables.deepStart(POSTGRES, REDIS, RUSTFS, EDGE, TEMPORAL).join();
    }

    private Infra() {
    }

    static String jdbcUrl(String database) {
        return "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/" + database;
    }

    static Connection superuser() throws SQLException {
        return DriverManager.getConnection(jdbcUrl("postgres"), "postgres", "postgres");
    }

    /** Redis, as a test reads or damages it directly. */
    public static String redis() {
        return "redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379);
    }

    static String redisHost() {
        return REDIS.getHost();
    }

    static int redisPort() {
        return REDIS.getMappedPort(6379);
    }

    /** RustFS's S3 API, as the services and a client on this machine reach it. */
    public static String rustfs() {
        return "http://" + RUSTFS.getHost() + ":" + RUSTFS.getMappedPort(9000);
    }

    /** The edge cache, as a viewer reaches it. */
    public static String edge() {
        return "http://" + EDGE.getHost() + ":" + EDGE.getMappedPort(80);
    }

    public static String temporal() {
        return TEMPORAL.getHost() + ":" + TEMPORAL.getMappedPort(7233);
    }
}
