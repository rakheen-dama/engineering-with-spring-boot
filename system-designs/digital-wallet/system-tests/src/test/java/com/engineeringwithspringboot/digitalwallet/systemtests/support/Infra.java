package com.engineeringwithspringboot.digitalwallet.systemtests.support;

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
 * The design's infrastructure, started once per test JVM with compose.yaml's images: Postgres (the compose project's
 * init scripts: a database and a user per service, and a replication user) and Kafka. Episode 11's streaming replica
 * starts on first use. Each {@link SystemUnderTest} gets its own databases and topics on them.
 */
public final class Infra {

    static final Network NETWORK = Network.newNetwork();

    /** Server settings; the replica gets the same, as a standby needs at least the primary's. */
    private static final String[] PRIMARY_SETTINGS = {"-c", "max_connections=400", "-c", "max_prepared_transactions=64"};

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine")
            .withNetwork(NETWORK).withNetworkAliases("postgres")
            .withDatabaseName("postgres").withUsername("postgres").withPassword("postgres")
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../postgres/init.sql")),
                    "/docker-entrypoint-initdb.d/init.sql")
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../postgres/replication.sh"), 0755),
                    "/docker-entrypoint-initdb.d/replication.sh")
            // Prepared transactions for episode 12's two-phase option (0, the default, turns them off). Every system
            // brings its own pools, and episode 12 four shards each.
            .withCommand(concat("postgres", PRIMARY_SETTINGS));

    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.4.0");

    private static volatile GenericContainer<?> replica;

    static {
        Startables.deepStart(POSTGRES, KAFKA).join();
    }

    private Infra() {
    }

    private static String[] concat(String first, String... rest) {
        var all = new String[rest.length + 1];
        all[0] = first;
        System.arraycopy(rest, 0, all, 1, rest.length);
        return all;
    }

    /** Episode 11: a hot standby of the test Postgres (postgres/replica-start.sh, as in compose.yaml). */
    public static synchronized void startReplica() {
        if (replica != null) {
            return;
        }
        var container = new GenericContainer<>("postgres:18.7-alpine")
                .withNetwork(NETWORK)
                .withEnv("PRIMARY_HOST", "postgres")
                .withEnv("PGPASSWORD", "replicator")
                .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../postgres/replica-start.sh"), 0755),
                        "/replication/replica-start.sh")
                .withCreateContainerCmdModifier(cmd -> cmd.withUser("postgres")
                        .withEntrypoint("/bin/sh", "/replication/replica-start.sh"))
                .withCommand(PRIMARY_SETTINGS)          // a standby needs at least the primary's
                .withExposedPorts(5432)
                .withLogConsumer(frame -> System.out.print("replica | " + frame.getUtf8String()))
                .waitingFor(Wait.forLogMessage(".*ready to accept read-only connections.*", 1)
                        .withStartupTimeout(Duration.ofMinutes(2)));
        container.start();
        replica = container;
    }

    static boolean replicaRunning() {
        return replica != null;
    }

    static String jdbcUrl(String database) {
        return "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/" + database;
    }

    static String replicaJdbcUrl(String database) {
        return "jdbc:postgresql://" + replica.getHost() + ":" + replica.getMappedPort(5432) + "/" + database;
    }

    static String kafka() {
        return KAFKA.getBootstrapServers();
    }

    static Connection superuser() throws SQLException {
        return DriverManager.getConnection(jdbcUrl("postgres"), "postgres", "postgres");
    }

    static Connection superuser(String database) throws SQLException {
        return DriverManager.getConnection(jdbcUrl(database), "postgres", "postgres");
    }

    static Connection replicaSuperuser(String database) throws SQLException {
        return DriverManager.getConnection(replicaJdbcUrl(database), "postgres", "postgres");
    }
}
