package com.engineeringwithspringboot.postgres.replication;

import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.postgres.ReplicaProperties;
import com.engineeringwithspringboot.postgres.TestcontainersConfiguration;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Duration;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Test-only: a primary and a hot standby streaming its WAL, set up by the same scripts as compose.yaml
 * ({@code replication/}). The primary names the standby {@code replica1} in {@code synchronous_standby_names}.
 * Tests may pause the standby's replay, cut it off, kill the primary and promote the standby, so each test
 * class (or test) starts its own pair, never the shared Postgres.
 */
final class ReplicatedPostgres implements AutoCloseable {

    private static final String DB = "social";

    private final Network network = Network.newNetwork();

    private final PostgreSQLContainer primary = new PostgreSQLContainer(TestcontainersConfiguration.POSTGRES)
            .withNetwork(network).withNetworkAliases("primary")
            .withDatabaseName(DB).withUsername(DB).withPassword(DB)
            .withCommand("postgres") // fsync stays on (Testcontainers' default command turns it off)
            .withEnv("REPLICATOR_PASSWORD", "replicator")
            .withCopyFileToContainer(MountableFile.forHostPath("replication/primary-init.sh", 0755),
                    "/docker-entrypoint-initdb.d/20-replication.sh");

    private final GenericContainer<?> replica = new GenericContainer<>(TestcontainersConfiguration.POSTGRES)
            .withNetwork(network)
            .withEnv("PRIMARY_HOST", "primary").withEnv("PGPASSWORD", "replicator")
            .withCopyFileToContainer(MountableFile.forHostPath("replication/replica-start.sh", 0755),
                    "/replication/replica-start.sh")
            .withCreateContainerCmdModifier(cmd -> cmd.withUser("postgres")
                    .withEntrypoint("/bin/sh", "/replication/replica-start.sh"))
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*ready to accept read-only connections.*", 1));

    private HikariDataSource primaryPool;
    private HikariDataSource replicaPool;

    ReplicatedPostgres start() {
        try {
            primary.start();
            replica.start();
            primaryPool = pool(primary.getJdbcUrl());
            replicaPool = pool(replicaProperties().url());
            Flyway.configure().dataSource(primaryPool).load().migrate();
            awaitReplayed();
            return this;
        } catch (RuntimeException e) {
            close();
            throw e;
        }
    }

    HikariDataSource primaryDataSource() {
        return primaryPool;
    }

    JdbcClient primary() {
        return JdbcClient.create(primaryPool);
    }

    JdbcClient replica() {
        return JdbcClient.create(replicaPool);
    }

    /** Where the app's {@code Replica} bean should point. */
    ReplicaProperties replicaProperties() {
        return new ReplicaProperties("jdbc:postgresql://%s:%d/%s".formatted(replica.getHost(), replica.getMappedPort(5432), DB),
                DB, DB);
    }

    String primaryLsn() {
        return primary().sql("SELECT pg_current_wal_lsn()::text").query(String.class).single();
    }

    String replayedLsn() {
        return replica().sql("SELECT pg_last_wal_replay_lsn()::text").query(String.class).single();
    }

    /** Waits until the standby has applied everything the primary has written so far. */
    void awaitReplayed() {
        var target = primaryLsn();
        await().atMost(Duration.ofSeconds(30)).until(() ->
                replica().sql("SELECT pg_last_wal_replay_lsn() >= ?::pg_lsn").param(target).query(Boolean.class).single());
    }

    void pauseReplay() {
        replica().sql("SELECT pg_wal_replay_pause()").query().singleValue();
        await().until(() -> "paused".equals(replica().sql("SELECT pg_get_wal_replay_pause_state()").query(String.class).single()));
    }

    void resumeReplay() {
        replica().sql("SELECT pg_wal_replay_resume()").query().singleValue();
    }

    /**
     * A network partition, as far as replication can tell: the standby forgets where its primary is and stops
     * its WAL receiver. The primary sees no standby in pg_stat_replication.
     */
    void cutStandbyOff() {
        replica().sql("ALTER SYSTEM SET primary_conninfo = ''").update();
        replica().sql("SELECT pg_reload_conf()").query().singleValue();
        await().atMost(Duration.ofSeconds(30))
                .until(() -> primary().sql("SELECT count(*) FROM pg_stat_replication").query(Long.class).single() == 0);
    }

    /** Commits waiting for a synchronous standby to confirm them. */
    long waitingForStandby() {
        return primary().sql("SELECT count(*) FROM pg_stat_activity WHERE wait_event = 'SyncRep'").query(Long.class).single();
    }

    /** SIGKILL: no shutdown, no last word to anyone. */
    void killPrimary() {
        primary.getDockerClient().killContainerCmd(primary.getContainerId()).exec();
        primaryPool.close();
    }

    /** The standby becomes a primary with what it had replayed. */
    void promoteStandby() {
        replica().sql("SELECT pg_promote(true, 60)").query(Boolean.class).single();
    }

    @Override
    public void close() {
        if (replicaPool != null) replicaPool.close();
        if (primaryPool != null) primaryPool.close();
        replica.stop();
        primary.stop();
        network.close();
    }

    private static HikariDataSource pool(String url) {
        var config = new HikariConfig();
        config.setJdbcUrl(url);
        config.setUsername(DB);
        config.setPassword(DB);
        config.setMaximumPoolSize(10);
        config.setConnectionTimeout(5_000);
        return new HikariDataSource(config);
    }
}
