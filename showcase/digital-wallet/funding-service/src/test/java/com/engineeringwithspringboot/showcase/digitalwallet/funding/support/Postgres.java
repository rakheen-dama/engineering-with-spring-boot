package com.engineeringwithspringboot.showcase.digitalwallet.funding.support;

import java.nio.file.Path;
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

    /** A database of its own for a service that a test starts and kills, with the same owner and rights. */
    public static String another(String database) {
        try (var admin = DriverManager.getConnection(url("postgres"), "postgres", "postgres");
             var statement = admin.createStatement()) {
            statement.execute("CREATE DATABASE " + database + " OWNER funding");
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        return url(database);
    }

    public static String url(String database) {
        return "jdbc:postgresql://" + SERVER.getHost() + ":" + SERVER.getMappedPort(5432) + "/" + database;
    }
}
