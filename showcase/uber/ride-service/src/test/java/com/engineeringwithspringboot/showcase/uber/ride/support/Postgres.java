package com.engineeringwithspringboot.showcase.uber.ride.support;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/** Compose's Postgres with compose's init script (the real user and their rights), one for the whole test run. */
public final class Postgres {

    public static final String PASSWORD = "test-password";
    private static final AtomicInteger DATABASES = new AtomicInteger();

    private static final PostgreSQLContainer SERVER = new PostgreSQLContainer("postgres:18.7-alpine")
            .withCreateContainerCmdModifier(Containers.limits(512))
            .withDatabaseName("postgres").withUsername("postgres").withPassword("postgres")
            .withCommand("postgres", "-c", "max_connections=100")
            .withEnv("RIDE_DB_PASSWORD", PASSWORD).withEnv("TEMPORAL_DB_PASSWORD", PASSWORD)
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../postgres/init.sh"), 0755),
                    "/docker-entrypoint-initdb.d/init.sh");

    static {
        SERVER.start();
    }

    private Postgres() {
    }

    public static String url(String database) {
        return url(database, port());
    }

    /** Through something that listens on this port. */
    public static String url(String database, int port) {
        return "jdbc:postgresql://" + host() + ":" + port + "/" + database;
    }

    public static String host() {
        return SERVER.getHost();
    }

    public static int port() {
        return SERVER.getMappedPort(5432);
    }

    /** Another database on this server, with the same user and rights. Returns its name. */
    public static String another() {
        var name = "rides_" + DATABASES.incrementAndGet();
        admin("postgres", "CREATE DATABASE " + name + " OWNER ride", "REVOKE CONNECT, TEMPORARY ON DATABASE " + name + " FROM PUBLIC");
        return name;
    }

    public static Connection connect(String database) throws SQLException {
        return DriverManager.getConnection(url(database), "postgres", "postgres");
    }

    /** Runs statements as the administrator, each on its own. */
    public static void admin(String database, String... statements) {
        try (var admin = connect(database); var statement = admin.createStatement()) {
            for (var sql : statements) {
                statement.execute(sql);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** How many transactions wait for a lock in this database. */
    public static int waiting(String database) {
        try (var admin = connect("postgres"); var ask = admin.prepareStatement(
                "SELECT count(*) FROM pg_stat_activity WHERE datname = ? AND wait_event_type = 'Lock'")) {
            ask.setString(1, database);
            try (var rows = ask.executeQuery()) {
                rows.next();
                return rows.getInt(1);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The database is gone until this is closed: every connection is cut and no new one is let in. */
    public static AutoCloseable away(String database) {
        admin("postgres", "ALTER DATABASE " + database + " ALLOW_CONNECTIONS false",
                "SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = '" + database + "'");
        return () -> admin("postgres", "ALTER DATABASE " + database + " ALLOW_CONNECTIONS true");
    }
}
