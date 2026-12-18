package com.engineeringwithspringboot.showcase.digitalwallet.wallet.support;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/** Compose's Postgres with compose's init script (the real users and their rights), one for the whole test run. */
public final class Postgres {

    public static final String PASSWORD = "test-password";

    private static final PostgreSQLContainer SERVER = new PostgreSQLContainer("postgres:18.7-alpine")
            .withDatabaseName("postgres").withUsername("postgres").withPassword("postgres")
            .withCommand("postgres", "-c", "max_connections=100")
            .withEnv("WALLET_OWNER_DB_PASSWORD", PASSWORD).withEnv("WALLET_DB_PASSWORD", PASSWORD)
            .withEnv("FUNDING_DB_PASSWORD", PASSWORD).withEnv("NOTIFICATION_DB_PASSWORD", PASSWORD)
            .withEnv("OUTSIDE_DB_PASSWORD", PASSWORD)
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

    /** Another wallet database on this server, with the same users and rights, for a test that can't share. */
    public static String another(String name) throws SQLException {
        try (var admin = as("postgres", "postgres", "postgres"); var statement = admin.createStatement()) {
            statement.execute("CREATE DATABASE " + name + " OWNER wallet_owner");
            statement.execute("REVOKE CONNECT, TEMPORARY ON DATABASE " + name + " FROM PUBLIC");
            statement.execute("GRANT CONNECT ON DATABASE " + name + " TO wallet");
        }
        return url(name);
    }

    /** As the administrator: whoever opens psql. */
    public static Connection admin() throws SQLException {
        return as("postgres", "postgres", "wallet");
    }

    /** Runs statements as the administrator, each on its own. */
    public static void admin(String... statements) {
        try (var admin = admin(); var statement = admin.createStatement()) {
            for (var sql : statements) {
                statement.execute(sql);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** As the service itself. */
    public static Connection wallet() throws SQLException {
        return as("wallet", PASSWORD, "wallet");
    }

    public static Connection as(String user, String password, String database) throws SQLException {
        return DriverManager.getConnection(url(database), user, password);
    }
}
