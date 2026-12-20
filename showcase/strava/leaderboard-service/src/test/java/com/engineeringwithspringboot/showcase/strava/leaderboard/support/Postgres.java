package com.engineeringwithspringboot.showcase.strava.leaderboard.support;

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
            .withEnv("ACTIVITY_DB_PASSWORD", PASSWORD).withEnv("LEADERBOARD_DB_PASSWORD", PASSWORD)
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../postgres/init.sh"), 0755),
                    "/docker-entrypoint-initdb.d/init.sh");

    static {
        SERVER.start();
    }

    private Postgres() {
    }

    public static String url(String database) {
        return "jdbc:postgresql://" + SERVER.getHost() + ":" + SERVER.getMappedPort(5432) + "/" + database;
    }

    /** Another database on this server, with the same user and rights. Returns its name. */
    public static String another() {
        var name = "leaderboard_" + DATABASES.incrementAndGet();
        admin("postgres", "CREATE DATABASE " + name + " OWNER leaderboard", "REVOKE CONNECT, TEMPORARY ON DATABASE " + name + " FROM PUBLIC");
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

    /** The database is gone until this is closed: every connection is cut and no new one is let in. */
    public static AutoCloseable away(String database) {
        admin("postgres", "ALTER DATABASE " + database + " ALLOW_CONNECTIONS false",
                "SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = '" + database + "'");
        return () -> admin("postgres", "ALTER DATABASE " + database + " ALLOW_CONNECTIONS true");
    }
}
