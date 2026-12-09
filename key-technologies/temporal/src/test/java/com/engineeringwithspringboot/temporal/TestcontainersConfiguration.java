package com.engineeringwithspringboot.temporal;

import java.time.Duration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.startupcheck.OneShotStartupCheckStrategy;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * The same cluster as compose.yaml, with the same image tags: Postgres, the one-off schema job,
 * then a self-hosted Temporal server with 16 history shards. One per test JVM (it takes ~20 s).
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    static final String TEMPORAL_VERSION = "1.32.3";

    @Bean(destroyMethod = "close")
    Network network() {
        return Network.newNetwork();
    }

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres(Network network) {
        return new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"))
                .withNetwork(network).withNetworkAliases("postgres")
                .withDatabaseName("shop").withUsername("temporal").withPassword("temporal");
    }

    /** Runs temporal/setup-schema.sh and exits; start() returns once it has exited with 0. */
    @Bean
    GenericContainer<?> temporalSchema(Network network, PostgreSQLContainer postgres) {
        return new GenericContainer<>(DockerImageName.parse("temporalio/admin-tools:" + TEMPORAL_VERSION))
                .withNetwork(network)
                .withEnv("POSTGRES_SEEDS", "postgres")
                .withEnv("POSTGRES_USER", "temporal")
                .withEnv("SQL_PASSWORD", "temporal")
                .withCopyFileToContainer(MountableFile.forHostPath("temporal/setup-schema.sh"), "/setup-schema.sh")
                .withCreateContainerCmdModifier(cmd -> cmd.withEntrypoint("/bin/sh", "/setup-schema.sh"))
                .withStartupCheckStrategy(new OneShotStartupCheckStrategy().withTimeout(Duration.ofMinutes(2)))
                .dependsOn(postgres);
    }

    @Bean
    GenericContainer<?> temporalServer(Network network, GenericContainer<?> temporalSchema) {
        return new GenericContainer<>(DockerImageName.parse("temporalio/server:" + TEMPORAL_VERSION))
                .withNetwork(network)
                .withEnv("DB", "postgres12")
                .withEnv("DB_PORT", "5432")
                .withEnv("POSTGRES_SEEDS", "postgres")
                .withEnv("POSTGRES_USER", "temporal")
                .withEnv("POSTGRES_PWD", "temporal")
                .withEnv("BIND_ON_IP", "0.0.0.0")
                .withEnv("NUM_HISTORY_SHARDS", "16")
                .withEnv("DYNAMIC_CONFIG_FILE_PATH", "/etc/temporal/dynamicconfig.yaml")
                .withCopyFileToContainer(MountableFile.forHostPath("temporal/dynamicconfig.yaml"), "/etc/temporal/dynamicconfig.yaml")
                .withExposedPorts(7233)
                .waitingFor(Wait.forListeningPort().withStartupTimeout(Duration.ofMinutes(2)))
                .dependsOn(temporalSchema);
    }

    @Bean
    DynamicPropertyRegistrar temporalEndpoints(GenericContainer<?> temporalServer, PostgreSQLContainer postgres) {
        return registry -> {
            registry.add("ewsb.temporal.target", () -> temporalServer.getHost() + ":" + temporalServer.getMappedPort(7233));
            registry.add("ewsb.temporal.store.url",
                    () -> "jdbc:postgresql://%s:%d/temporal".formatted(postgres.getHost(), postgres.getMappedPort(5432)));
        };
    }
}
