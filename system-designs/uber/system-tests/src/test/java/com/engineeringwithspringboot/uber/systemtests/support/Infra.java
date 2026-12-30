package com.engineeringwithspringboot.uber.systemtests.support;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * The design's infrastructure, started once per test JVM, with compose.yaml's images and settings: Postgres (the
 * compose project's init script makes the services' users), Kafka without automatic topic creation, three Redis servers
 * with their ACL users, and a Temporal dev server. Each {@link SystemUnderTest} gets its own databases, topics, key
 * prefixes and task queue on them.
 */
public final class Infra {

    static final int REDIS_NODES = 3;

    /** Nothing writes to the log by itself: episode 3 counts the server's WAL. */
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine")
            .withDatabaseName("postgres").withUsername("postgres").withPassword("postgres")
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../postgres/init.sql")),
                    "/docker-entrypoint-initdb.d/init.sql")
            .withCommand("postgres", "-c", "max_connections=300", "-c", "autovacuum=off",
                    "-c", "checkpoint_timeout=1h", "-c", "max_wal_size=4GB");

    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.4.0")
            .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false");

    static final List<GenericContainer<?>> REDIS = IntStream.range(0, REDIS_NODES).mapToObj(Infra::redisNode).toList();

    static final GenericContainer<?> TEMPORAL = new GenericContainer<>("temporalio/temporal:1.10.1")
            .withCommand("server", "start-dev", "--ip", "0.0.0.0", "--headless")
            .withExposedPorts(7233)
            .waitingFor(Wait.forLogMessage(".*Temporal Server:.*", 1));

    static {
        Startables.deepStart(Stream.concat(Stream.of(POSTGRES, KAFKA, TEMPORAL), REDIS.stream())).join();
    }

    private Infra() {
    }

    /** compose.yaml's users, and one for the tests: INFO is forbidden to the services. */
    private static GenericContainer<?> redisNode(int index) {
        var command = new ArrayList<>(List.of("redis-server", "--save", "", "--appendonly", "no",
                "--user", "default", "off",
                "--user", "location", "on", ">location", "~geo:*", "+@all", "-@admin", "-@dangerous",
                "--user", "tests", "on", ">tests", "~*", "+@all"));
        if (index == 0) {
            command.addAll(List.of("--user", "matching", "on", ">matching", "~match:*", "+@all", "-@admin", "-@dangerous"));
        }
        return new GenericContainer<>("redis:8.12.1-alpine").withExposedPorts(6379)
                .withCommand(command.toArray(String[]::new))
                .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*", 1));
    }

    public static String jdbcUrl(String database) {
        return "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/" + database;
    }

    public static Connection superuser(String database) throws SQLException {
        return DriverManager.getConnection(jdbcUrl(database), "postgres", "postgres");
    }

    static String kafka() {
        return KAFKA.getBootstrapServers();
    }

    public static String redis(int node) {
        return "redis://" + REDIS.get(node).getHost() + ":" + REDIS.get(node).getMappedPort(6379);
    }

    static String temporal() {
        return TEMPORAL.getHost() + ":" + TEMPORAL.getMappedPort(7233);
    }
}
