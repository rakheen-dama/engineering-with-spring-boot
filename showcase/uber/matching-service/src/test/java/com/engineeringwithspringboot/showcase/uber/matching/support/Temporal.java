package com.engineeringwithspringboot.showcase.uber.matching.support;

import java.nio.file.Path;
import java.time.Duration;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.startupcheck.OneShotStartupCheckStrategy;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Compose's Temporal: the real server on Postgres, with compose's own scripts for its tables and its namespace, at an address that
 * it keeps.
 */
public final class Temporal {

    private static final String PASSWORD = "test-password";
    private static final String TOOLS = "temporalio/admin-tools:1.32.3";
    private static Temporal shared;

    private final int port = Containers.freePort();
    private final Network network = Network.newNetwork();
    private final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18.7-alpine")
            .withCreateContainerCmdModifier(Containers.limits(512)).withNetwork(network).withNetworkAliases("postgres")
            .withDatabaseName("postgres").withUsername("postgres").withPassword("postgres")
            .withCommand("postgres", "-c", "max_connections=160")
            .withEnv("RIDE_DB_PASSWORD", PASSWORD).withEnv("TEMPORAL_DB_PASSWORD", PASSWORD)
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../postgres/init.sh"), 0755),
                    "/docker-entrypoint-initdb.d/init.sh");
    private final GenericContainer<?> server = new GenericContainer<>("temporalio/server:1.32.3")
            .withCreateContainerCmdModifier(Containers.limits(512, port, 7233)).withExposedPorts(7233)
            .withNetwork(network).withNetworkAliases("temporal")
            .withEnv("DB", "postgres12").withEnv("DB_PORT", "5432").withEnv("POSTGRES_SEEDS", "postgres")
            .withEnv("POSTGRES_USER", "temporal").withEnv("POSTGRES_PWD", PASSWORD).withEnv("BIND_ON_IP", "0.0.0.0")
            .withEnv("NUM_HISTORY_SHARDS", "16").withEnv("LOG_LEVEL", "warn")
            .withEnv("DYNAMIC_CONFIG_FILE_PATH", "/etc/temporal/dynamicconfig.yaml")
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../temporal/dynamicconfig.yaml")),
                    "/etc/temporal/dynamicconfig.yaml")
            .waitingFor(Wait.forListeningPort());

    private Temporal() {
    }

    public static synchronized Temporal shared() {
        if (shared == null) {
            shared = notStarted();
            shared.start();
        }
        return shared;
    }

    /** It has its address already. */
    public static Temporal notStarted() {
        return new Temporal();
    }

    public String address() {
        return "127.0.0.1:" + port;
    }

    public void start() {
        postgres.start();
        job("setup-schema.sh", "SQL_PASSWORD", PASSWORD, "", "");
        server.start();
        job("setup-namespace.sh", "TEMPORAL_ADDRESS", "temporal:7233", "NAMESPACE", "kerbline");
    }

    private void job(String script, String name, String value, String another, String anothers) {
        try (var tools = new GenericContainer<>(TOOLS)) {
            tools.withCreateContainerCmdModifier(cmd -> {
                Containers.limits(128).accept(cmd);
                cmd.withEntrypoint("/bin/sh", "/" + script);
            }).withNetwork(network).withEnv(name, value)
                    .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../temporal/" + script)), "/" + script)
                    .withStartupCheckStrategy(new OneShotStartupCheckStrategy().withTimeout(Duration.ofMinutes(2)));
            if (!another.isEmpty()) {
                tools.withEnv(another, anothers);
            }
            tools.start();
        }
    }

    /** SIGKILL. */
    public void kill() {
        Containers.kill(server);
    }

    /** After {@link #kill}: with everything it knew. */
    public void startAgain() {
        Containers.start(server);
    }

    public void stop() {
        server.stop();
        postgres.stop();
        network.close();
    }
}
