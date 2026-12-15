package com.engineeringwithspringboot.webhooks.systemtests.support;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * The design's infrastructure, started once per test JVM, with compose.yaml's images: one Postgres (the compose
 * project's init script makes a user and a database per service) and one Kafka. Each {@link SystemUnderTest}
 * gets its own databases and topics on them.
 */
public final class Infra {

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine")
            .withDatabaseName("postgres").withUsername("postgres").withPassword("postgres")
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../postgres/init.sql")),
                    "/docker-entrypoint-initdb.d/init.sql")
            .withCommand("postgres", "-c", "max_connections=200");

    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.4.0");

    static {
        Startables.deepStart(POSTGRES, KAFKA).join();
    }

    private Infra() {
    }

    static String jdbcUrl(String database) {
        return "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/" + database;
    }

    static String kafka() {
        return KAFKA.getBootstrapServers();
    }

    static Connection superuser() throws SQLException {
        return DriverManager.getConnection(jdbcUrl("postgres"), "postgres", "postgres");
    }
}
