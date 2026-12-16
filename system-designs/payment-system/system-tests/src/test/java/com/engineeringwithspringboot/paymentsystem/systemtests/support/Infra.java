package com.engineeringwithspringboot.paymentsystem.systemtests.support;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * The design's infrastructure, started once per test JVM, with compose.yaml's images, on one Docker network (Kafka
 * Connect reaches Postgres as {@code postgres} and Kafka as {@code kafka:19092}). Each {@link SystemUnderTest} gets its
 * own databases, replication slot, connector, topics and Redis key prefix on them. Kafka Connect can be stopped and a
 * new one started in its place (episode 6: the change stream's process dies; the slot keeps the WAL).
 */
public final class Infra {

    static final Network NETWORK = Network.newNetwork();

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine")
            .withNetwork(NETWORK).withNetworkAliases("postgres")
            .withDatabaseName("postgres").withUsername("postgres").withPassword("postgres")
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../postgres/init.sql")),
                    "/docker-entrypoint-initdb.d/init.sql")
            // A slot and a WAL sender per system; systems drop theirs when they close.
            .withCommand("postgres", "-c", "wal_level=logical", "-c", "max_connections=300",
                    "-c", "max_replication_slots=32", "-c", "max_wal_senders=32");

    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.4.0")
            .withNetwork(NETWORK)
            .withListener("kafka:19092");          // a second listener, for Kafka Connect inside the network

    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8.12.1-alpine")
            .withExposedPorts(6379)
            .withCommand("redis-server", "--save", "", "--appendonly", "no")
            .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*", 1));

    private static volatile GenericContainer<?> connect = connectContainer();

    static {
        Startables.deepStart(POSTGRES, KAFKA, REDIS).join();
        connect.start();
    }

    private Infra() {
    }

    private static GenericContainer<?> connectContainer() {
        return new GenericContainer<>("quay.io/debezium/connect:3.7.1.Final")
                .withNetwork(NETWORK)
                .withEnv("BOOTSTRAP_SERVERS", "kafka:19092")
                .withEnv("GROUP_ID", "ewsb-payment-system")
                .withEnv("CONFIG_STORAGE_TOPIC", "connect_configs")
                .withEnv("OFFSET_STORAGE_TOPIC", "connect_offsets")
                .withEnv("STATUS_STORAGE_TOPIC", "connect_statuses")
                .withEnv("OFFSET_FLUSH_INTERVAL_MS", "1000")
                .withEnv("HEAP_OPTS", "-Xms256m -Xmx512m")
                .withExposedPorts(8083)
                .waitingFor(Wait.forHttp("/connectors").forStatusCode(200).withStartupTimeout(Duration.ofMinutes(3)));
    }

    static String jdbcUrl(String database) {
        return "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/" + database;
    }

    static String kafka() {
        return KAFKA.getBootstrapServers();
    }

    static String redis() {
        return "redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379);
    }

    /** Kafka Connect's REST API as the services (and tests) on this machine reach it. */
    public static String connectUrl() {
        return "http://" + connect.getHost() + ":" + connect.getMappedPort(8083);
    }

    /** Kills Kafka Connect, as a crash of the change stream's process would. */
    public static void stopConnect() {
        connect.stop();
    }

    /**
     * A new Kafka Connect in its place: same group and storage topics, so it reads the connectors' configs and the
     * WAL positions they had saved, and carries on from there.
     */
    public static void startConnect() {
        var replacement = connectContainer();
        replacement.start();
        connect = replacement;
    }

    static Connection superuser() throws SQLException {
        return DriverManager.getConnection(jdbcUrl("postgres"), "postgres", "postgres");
    }
}
