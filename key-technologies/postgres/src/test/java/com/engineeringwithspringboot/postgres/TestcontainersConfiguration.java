package com.engineeringwithspringboot.postgres;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Same image tags, {@code max_connections} and PgBouncer settings as compose.yaml. This shared Postgres has
 * no standby: episodes 9 and 9b start their own pair ({@code ReplicatedPostgres}).
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    public static final DockerImageName POSTGIS = DockerImageName.parse("imresamu/postgis:18-3.6.1-alpine3.23")
            .asCompatibleSubstituteFor("postgres");
    public static final DockerImageName PGBOUNCER = DockerImageName.parse("edoburu/pgbouncer:v1.26.1-p0");

    @Bean(destroyMethod = "close")
    Network network() {
        return Network.newNetwork();
    }

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres(Network network) {
        return new PostgreSQLContainer(POSTGIS)
                .withNetwork(network).withNetworkAliases("postgres")
                .withDatabaseName("social").withUsername("social").withPassword("social")
                .withCommand("postgres", "-c", "max_connections=30");
    }

    /** Episode 7b. Connects to Postgres lazily, so it may start before Flyway has created the {@code app} role. */
    @Bean
    GenericContainer<?> pgbouncerContainer(Network network, PostgreSQLContainer postgres) {
        return new GenericContainer<>(PGBOUNCER)
                .withNetwork(network)
                .withEnv("DB_HOST", "postgres").withEnv("DB_NAME", "social")
                .withEnv("DB_USER", "app").withEnv("DB_PASSWORD", "app")
                .withEnv("AUTH_TYPE", "scram-sha-256").withEnv("POOL_MODE", "transaction")
                .withEnv("DEFAULT_POOL_SIZE", "10").withEnv("MAX_CLIENT_CONN", "1000")
                .withEnv("MAX_PREPARED_STATEMENTS", "200")
                .withExposedPorts(5432)
                .dependsOn(postgres)
                .waitingFor(Wait.forListeningPort());
    }

    @Bean
    DynamicPropertyRegistrar endpoints(PostgreSQLContainer postgres, GenericContainer<?> pgbouncerContainer) {
        return registry -> {
            // No standby here, so the Replica bean points at the same server. Only episode 9 tells them apart.
            registry.add("ewsb.replica.url", postgres::getJdbcUrl);
            registry.add("ewsb.replica.username", postgres::getUsername);
            registry.add("ewsb.replica.password", postgres::getPassword);
            registry.add("ewsb.pgbouncer.url",
                    () -> "jdbc:postgresql://%s:%d/social".formatted(pgbouncerContainer.getHost(), pgbouncerContainer.getMappedPort(5432)));
            registry.add("ewsb.pgbouncer.username", () -> "app");
            registry.add("ewsb.pgbouncer.password", () -> "app");
        };
    }
}
