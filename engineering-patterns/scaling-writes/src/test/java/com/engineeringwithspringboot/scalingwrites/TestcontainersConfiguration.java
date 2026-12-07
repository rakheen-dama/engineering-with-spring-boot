package com.engineeringwithspringboot.scalingwrites;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Real Postgres and Kafka. No mocks for the things whose write cost we measure. */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"))
                // Unlike the other modules, fsync stays ON: commit cost is part of the lesson.
                // The write-cost contract reads WAL volume, so nothing else may write WAL behind
                // its back: no autovacuum, and no checkpoint (and its full-page images) mid-test.
                .withCommand("postgres",
                        "-c", "autovacuum=off",
                        "-c", "checkpoint_timeout=1h",
                        "-c", "max_wal_size=8GB",
                        "-c", "max_connections=300");
    }

    @Bean
    @ServiceConnection
    KafkaContainer kafka() {
        return new KafkaContainer(DockerImageName.parse("apache/kafka:4.2.2"));
    }
}
