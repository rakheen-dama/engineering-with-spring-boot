package com.engineeringwithspringboot.showcase.strava.activity.support;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/** Compose's Postgres with compose's init script (the real users and their rights), one for the whole test run. */
public final class Postgres {

    public static final String PASSWORD = "test-password";

    private static final PostgreSQLContainer SERVER = new PostgreSQLContainer("postgres:18.7-alpine")
            .withCreateContainerCmdModifier(Containers.limits(768))
            .withDatabaseName("postgres").withUsername("postgres").withPassword("postgres")
            .withCommand("postgres", "-c", "max_connections=250")
            .withEnv("ACTIVITY_DB_PASSWORD", PASSWORD).withEnv("LEADERBOARD_DB_PASSWORD", PASSWORD)
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../postgres/init.sh"), 0755),
                    "/docker-entrypoint-initdb.d/init.sh");

    static {
        SERVER.start();
    }

    private Postgres() {
    }

    public static String host() {
        return SERVER.getHost();
    }

    public static int port() {
        return SERVER.getMappedPort(5432);
    }

    /** The four shards called {@code <name>_0} to {@code <name>_3}, as ACTIVITY_DB_URLS. */
    public static String urls(String name) {
        return urls(name, port());
    }

    public static String urls(String name, int port) {
        return IntStream.range(0, 4).mapToObj(i -> "jdbc:postgresql://" + host() + ":" + port + "/" + name + "_" + i)
                .collect(Collectors.joining(","));
    }

    /** Four more databases with the same users and rights, for a test that can't share. */
    public static void another(String name) {
        for (int i = 0; i < 4; i++) {
            admin("CREATE DATABASE " + name + "_" + i + " OWNER activity",
                    "REVOKE CONNECT, TEMPORARY ON DATABASE " + name + "_" + i + " FROM PUBLIC");
        }
    }

    /** Runs statements as the administrator, each on its own. */
    public static void admin(String... statements) {
        try (var admin = as("postgres", "postgres", "postgres"); var statement = admin.createStatement()) {
            for (var sql : statements) {
                statement.execute(sql);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** As whoever opens psql on a shard. */
    public static Connection open(String database) throws SQLException {
        return as("postgres", "postgres", database);
    }

    /** How many transactions wait for a lock in this database. */
    public static int waiting(Connection connection) throws SQLException {
        try (var statement = connection.createStatement(); var rows = statement.executeQuery("""
                SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock'""")) {
            rows.next();
            return rows.getInt(1);
        }
    }

    public static Connection as(String user, String password, String database) throws SQLException {
        return DriverManager.getConnection("jdbc:postgresql://" + host() + ":" + port() + "/" + database, user, password);
    }
}
