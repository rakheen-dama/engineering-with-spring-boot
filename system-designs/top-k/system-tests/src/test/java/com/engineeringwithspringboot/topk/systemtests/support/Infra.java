package com.engineeringwithspringboot.topk.systemtests.support;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Map;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * The design's infrastructure, started once per test JVM, with compose.yaml's images and settings: TimescaleDB
 * (the compose project's init script: the counter user, TimescaleDB in template1), Kafka without automatic topic
 * creation, and Redis with the two ACL users. Each {@link SystemUnderTest} gets its own shard databases, topics and
 * key prefixes on them.
 */
public final class Infra {

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("timescale/timescaledb:2.32.2-pg18").asCompatibleSubstituteFor("postgres"))
            .withDatabaseName("postgres").withUsername("postgres").withPassword("postgres")
            .withEnv("TIMESCALEDB_TELEMETRY", "off")
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../postgres/init.sql")),
                    "/docker-entrypoint-initdb.d/zz-init.sql")
            .withCommand("postgres", "-c", "max_connections=300");

    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.4.0")
            .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false");

    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8.12.1-alpine")
            .withExposedPorts(6379)
            .withCommand("redis-server", "--save", "", "--appendonly", "no",
                    "--user", "default", "off",
                    "--user", "topk", "on", ">topk", "~topk:*", "+@all", "-@admin", "-@dangerous",
                    "--user", "counter", "on", ">counter", "~approx:*", "+@all", "-@admin", "-@dangerous")
            .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*", 1));

    static {
        Startables.deepStart(POSTGRES, KAFKA, REDIS).join();
    }

    private Infra() {
    }

    static String jdbcUrl(String database) {
        return "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/" + database;
    }

    public static String kafka() {
        return KAFKA.getBootstrapServers();
    }

    public static Admin admin() {
        return Admin.create(Map.<String, Object>of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, kafka()));
    }

    static Connection superuser() throws SQLException {
        return DriverManager.getConnection(jdbcUrl("postgres"), "postgres", "postgres");
    }

    public static String redisUri() {
        return "redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379);
    }
}
