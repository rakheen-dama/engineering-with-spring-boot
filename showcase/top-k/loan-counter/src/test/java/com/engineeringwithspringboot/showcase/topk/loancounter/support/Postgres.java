package com.engineeringwithspringboot.showcase.topk.loancounter.support;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/** Compose's TimescaleDB with compose's init script (the real users and their rights), one for the whole test run. */
public final class Postgres {

    public static final String PASSWORD = "test-password-of-a-user";

    private static final PostgreSQLContainer SERVER = new PostgreSQLContainer(
            DockerImageName.parse("timescale/timescaledb:2.32.2-pg18").asCompatibleSubstituteFor("postgres"))
            .withCreateContainerCmdModifier(Containers.limits(768))
            .withDatabaseName("postgres").withUsername("postgres").withPassword("postgres")
            .withCommand("postgres", "-c", "max_connections=400", "-c", "fsync=off")
            .withEnv("TIMESCALEDB_TELEMETRY", "off")
            .withEnv("COUNTER_DB_PASSWORD", PASSWORD).withEnv("DESKS_DB_PASSWORD", PASSWORD)
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../postgres/init.sh"), 0755),
                    "/docker-entrypoint-initdb.d/zz-init.sh")
            .withStartupTimeout(Duration.ofMinutes(3));                       // the laptop may be busy

    static {
        SERVER.start();
    }

    private static int made;

    private Postgres() {
    }

    public static String url(String database) {
        return "jdbc:postgresql://" + SERVER.getHost() + ":" + SERVER.getMappedPort(5432) + "/" + database;
    }

    /** The addresses of so many new, empty shards, made as compose's init script makes them. */
    public static synchronized List<String> newShards(int count) {
        var urls = new ArrayList<String>();
        try (var connection = as("postgres", "postgres", "postgres"); var statement = connection.createStatement()) {
            made++;
            for (int shard = 0; shard < count; shard++) {
                var name = "t" + made + "_" + shard;
                statement.execute("CREATE DATABASE " + name + " OWNER counter TEMPLATE template1");
                urls.add(url(name));
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        return urls;
    }

    public static Connection as(String user, String password, String database) throws SQLException {
        return DriverManager.getConnection(url(database), user, password);
    }
}
