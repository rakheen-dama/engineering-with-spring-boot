package com.engineeringwithspringboot.timescaledb;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * The same image, database and settings as compose.yaml, with autovacuum off. Episode 7's contract counts the
 * server's WAL around a retention run; autovacuum on any table loaded by an earlier test (PG 18 enables data
 * checksums, so even hint bits are WAL-logged as full pages) would land in that count.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    public static final DockerImageName TIMESCALEDB =
            DockerImageName.parse("timescale/timescaledb:2.32.2-pg18").asCompatibleSubstituteFor("postgres");

    @Bean
    @ServiceConnection
    PostgreSQLContainer timescaledb() {
        return new PostgreSQLContainer(TIMESCALEDB)
                .withDatabaseName("metrics").withUsername("metrics").withPassword("metrics")
                .withEnv("TIMESCALEDB_TELEMETRY", "off")
                .withCommand("postgres", "-c", "autovacuum=off");
    }
}
