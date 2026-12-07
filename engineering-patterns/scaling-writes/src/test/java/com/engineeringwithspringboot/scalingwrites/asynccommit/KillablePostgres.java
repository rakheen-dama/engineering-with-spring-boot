package com.engineeringwithspringboot.scalingwrites.asynccommit;

import static org.awaitility.Awaitility.await;

import com.github.dockerjava.api.model.ExposedPort;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.DriverManager;
import java.time.Duration;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * A Postgres of its own that a test may {@code kill -9} and start again. Every other contract
 * shares the Spring context's Postgres, so that one must never die.
 *
 * <p>Two demo knobs, both documented in the Postgres docs. {@code fsync} stays on.
 * <ul>
 *   <li>{@code wal_writer_delay=10000ms}, its maximum (the default is 200 ms). The WAL writer
 *       writes async commits out of memory at most every 10 s, so the window a crash can lose
 *       is wide enough to see.</li>
 *   <li>{@code autovacuum=off}. An autovacuum commit flushes the WAL, and every async commit
 *       before it, at a moment the test does not choose.</li>
 * </ul>
 */
final class KillablePostgres implements AutoCloseable {

    /** Where Postgres has got to in the WAL, in bytes. */
    record WalPosition(long inserted, long written) {

        /** WAL that exists only in the server's memory: a kill -9 loses it. */
        long unwritten() {
            return inserted - written;
        }
    }

    private final PostgreSQLContainer container = new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"))
            .withCommand("postgres", "-c", "wal_writer_delay=10000ms", "-c", "autovacuum=off");

    private HikariDataSource dataSource;

    KillablePostgres start() {
        container.start();
        connect(container.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT));
        Flyway.configure().dataSource(dataSource).load().migrate();
        return this;
    }

    DataSource dataSource() {
        return dataSource;
    }

    /** SIGKILL the server (no shutdown, no last WAL flush), start it again, and reconnect. */
    void killAndRestart() {
        var docker = container.getDockerClient();
        var id = container.getContainerId();
        docker.killContainerCmd(id).exec(); // SIGKILL to the postmaster; the kernel kills the rest
        docker.waitContainerCmd(id).start().awaitStatusCode();
        dataSource.close();

        docker.startContainerCmd(id).exec();
        // Docker picks a new host port when a container starts again, so look it up.
        var bindings = docker.inspectContainerCmd(id).exec().getNetworkSettings().getPorts()
                .getBindings().get(ExposedPort.tcp(PostgreSQLContainer.POSTGRESQL_PORT));
        connect(Integer.parseInt(bindings[0].getHostPortSpec()));
    }

    WalPosition wal() {
        return jdbc().sql("""
                        SELECT pg_wal_lsn_diff(pg_current_wal_insert_lsn(), '0/0')::bigint,
                               pg_wal_lsn_diff(pg_current_wal_lsn(), '0/0')::bigint
                        """)
                .query((rs, _) -> new WalPosition(rs.getLong(1), rs.getLong(2))).single();
    }

    /**
     * WAL fsyncs since the server started, by every process. Backends publish their I/O
     * statistics when they exit, so the pool's connections are evicted first (their backends
     * exit and publish) and the total is read once it stops moving.
     */
    long walFsyncs() {
        dataSource.getHikariPoolMXBean().softEvictConnections();
        var sql = "SELECT coalesce(sum(fsyncs), 0)::bigint FROM pg_stat_io WHERE object = 'wal'";
        long[] last = {-1};
        await().pollDelay(Duration.ofMillis(300)).pollInterval(Duration.ofMillis(300)).atMost(Duration.ofSeconds(10))
                .until(() -> {
                    long now = jdbc().sql(sql).query(Long.class).single();
                    boolean settled = now == last[0];
                    last[0] = now;
                    return settled;
                });
        return last[0];
    }

    @Override
    public void close() {
        if (dataSource != null) dataSource.close();
        container.stop();
    }

    private JdbcClient jdbc() {
        return JdbcClient.create(dataSource);
    }

    /** Waits until the server accepts connections (after a kill, crash recovery replays the WAL first). */
    private void connect(int port) {
        var url = "jdbc:postgresql://%s:%d/%s".formatted(container.getHost(), port, container.getDatabaseName());
        await().atMost(Duration.ofSeconds(30)).ignoreExceptions().until(() -> {
            try (var connection = DriverManager.getConnection(url, container.getUsername(), container.getPassword())) {
                return connection.isValid(1);
            }
        });
        var config = new HikariConfig();
        config.setJdbcUrl(url);
        config.setUsername(container.getUsername());
        config.setPassword(container.getPassword());
        config.setMaximumPoolSize(10);
        dataSource = new HikariDataSource(config);
    }
}
