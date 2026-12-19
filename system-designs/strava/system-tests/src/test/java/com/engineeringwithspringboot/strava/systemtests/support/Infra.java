package com.engineeringwithspringboot.strava.systemtests.support;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * The design's infrastructure, started once per test JVM, with compose.yaml's images and settings: Postgres (the
 * compose project's init script makes the services' users), Kafka without automatic topic creation, Redis with the two
 * ACL users, and RustFS, which only starts when a test needs object storage. Each {@link SystemUnderTest} gets its own
 * databases, topics, bucket and key prefixes on them.
 */
public final class Infra {

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine")
            .withDatabaseName("postgres").withUsername("postgres").withPassword("postgres")
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../postgres/init.sql")),
                    "/docker-entrypoint-initdb.d/init.sql")
            .withCommand("postgres", "-c", "max_connections=300");

    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.4.0")
            .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false");

    /** compose.yaml's two users, and one for the tests: INFO and FLUSHALL are forbidden to the services. */
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8.12.1-alpine")
            .withExposedPorts(6379)
            .withCommand("redis-server", "--save", "", "--appendonly", "no",
                    "--user", "default", "off",
                    "--user", "live", "on", ">live", "~live:*", "+@all", "-@admin", "-@dangerous",
                    "--user", "leaderboard", "on", ">leaderboard", "~board:*", "+@all", "-@admin", "-@dangerous",
                    "--user", "tests", "on", ">tests", "~*", "+@all")
            .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*", 1));

    static {
        Startables.deepStart(POSTGRES, KAFKA, REDIS).join();
    }

    /** Started by the first test that asks for it. */
    private static final class Storage {

        static final GenericContainer<?> RUSTFS = new GenericContainer<>("rustfs/rustfs:1.0.7")
                .withExposedPorts(9000)
                .withEnv("RUSTFS_ACCESS_KEY", "rustfsadmin").withEnv("RUSTFS_SECRET_KEY", "rustfsadmin")
                .withEnv("RUSTFS_CONSOLE_ENABLE", "false")
                .waitingFor(Wait.forHttp("/health/ready").forPort(9000).forStatusCode(200));

        static {
            RUSTFS.start();
        }
    }

    private Infra() {
    }

    public static String jdbcUrl(String database) {
        return "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/" + database;
    }

    public static String kafka() {
        return KAFKA.getBootstrapServers();
    }

    public static Connection superuser(String database) throws SQLException {
        return DriverManager.getConnection(jdbcUrl(database), "postgres", "postgres");
    }

    public static String redisUri() {
        return "redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379);
    }

    public static String storage() {
        return "http://" + Storage.RUSTFS.getHost() + ":" + Storage.RUSTFS.getMappedPort(9000);
    }
}
