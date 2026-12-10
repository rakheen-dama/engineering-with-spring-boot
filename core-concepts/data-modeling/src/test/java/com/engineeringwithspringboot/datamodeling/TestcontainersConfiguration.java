package com.engineeringwithspringboot.datamodeling;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.cassandra.CassandraContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** The same images as compose.yaml. */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    public static final DockerImageName POSTGRES = DockerImageName.parse("postgres:18.7-alpine");
    public static final DockerImageName CASSANDRA = DockerImageName.parse("cassandra:5.0.9");

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer(POSTGRES)
                .withDatabaseName("marketplace").withUsername("marketplace").withPassword("marketplace")
                // Episode 5 counts the WAL one write produces. Background writers would add to it: autovacuum
                // is off (migrations ANALYZE what they load). A checkpoint makes the next change to each page log
                // a full 8 kB page image; it comes after checkpoint_timeout or once about half of max_wal_size has
                // been written, so both are set well beyond what a test run writes.
                .withCommand("postgres", "-c", "autovacuum=off", "-c", "checkpoint_timeout=1h",
                        "-c", "max_wal_size=10GB");
    }

    /** Episodes 7 and 7b. A single node with a small heap, as in compose.yaml. */
    @Bean
    @ServiceConnection
    CassandraContainer cassandra() {
        return new CassandraContainer(CASSANDRA)
                .withEnv("MAX_HEAP_SIZE", "512M")
                .withEnv("HEAP_NEWSIZE", "128M");
    }
}
