package com.engineeringwithspringboot.postgres;

import java.nio.file.Path;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * The same image as compose.yaml (built from {@code docker/Dockerfile}), the same {@code max_connections} and
 * the same PgBouncer config. This shared Postgres has no standby: episodes 9 and 9b start their own pair
 * ({@code ReplicatedPostgres}).
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    /** Built once per JVM; Docker's layer cache makes later builds instant. Kept, not deleted, after the run. */
    public static final DockerImageName POSTGRES = build();

    private static DockerImageName build() {
        var name = new ImageFromDockerfile("ewsb-postgres:18.7-postgis", false)
                .withFileFromPath(".", Path.of("docker"))
                .get();
        return DockerImageName.parse(name).asCompatibleSubstituteFor("postgres");
    }

    @Bean(destroyMethod = "close")
    Network network() {
        return Network.newNetwork();
    }

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres(Network network) {
        return new PostgreSQLContainer(POSTGRES)
                .withNetwork(network).withNetworkAliases("primary") // the host docker/pgbouncer.ini points at
                .withDatabaseName("social").withUsername("social").withPassword("social")
                .withCommand("postgres", "-c", "max_connections=30");
    }

    /** Episode 7b. Connects to Postgres lazily, so it may start before Flyway has created the {@code app} role. */
    @Bean
    GenericContainer<?> pgbouncerContainer(Network network, PostgreSQLContainer postgres) {
        return new GenericContainer<>(POSTGRES)
                .withNetwork(network)
                .withCopyFileToContainer(MountableFile.forHostPath("docker/pgbouncer.ini"), "/etc/pgbouncer/pgbouncer.ini")
                .withCopyFileToContainer(MountableFile.forHostPath("docker/userlist.txt"), "/etc/pgbouncer/userlist.txt")
                .withCreateContainerCmdModifier(cmd -> cmd.withUser("postgres")
                        .withEntrypoint("pgbouncer", "/etc/pgbouncer/pgbouncer.ini"))
                .withExposedPorts(6432)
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
                    () -> "jdbc:postgresql://%s:%d/social".formatted(pgbouncerContainer.getHost(), pgbouncerContainer.getMappedPort(6432)));
            registry.add("ewsb.pgbouncer.username", () -> "app");
            registry.add("ewsb.pgbouncer.password", () -> "app");
        };
    }
}
