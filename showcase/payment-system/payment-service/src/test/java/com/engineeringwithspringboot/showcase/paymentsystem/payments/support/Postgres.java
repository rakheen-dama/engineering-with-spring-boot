package com.engineeringwithspringboot.showcase.paymentsystem.payments.support;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/** Compose's Postgres with compose's init script (the real users and their rights), one for the whole test run. */
public final class Postgres {

    public static final String PASSWORD = "test-password";

    private static final PostgreSQLContainer SERVER = container();

    static {
        SERVER.start();
    }

    private Postgres() {
    }

    public static PostgreSQLContainer container() {
        var postgres = new PostgreSQLContainer("postgres:18.7-alpine")
                .withDatabaseName("postgres").withUsername("postgres").withPassword("postgres")
                .withCommand("postgres", "-c", "wal_level=logical", "-c", "max_connections=100")
                .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../postgres/init.sh"), 0755),
                        "/docker-entrypoint-initdb.d/init.sh");
        for (var user : new String[] {"PAYMENTS_DB", "VAULT_DB", "RECONCILIATION_DB", "WEBHOOKS_DB", "CARDNETWORK_DB",
                "SHOP_DB", "PAYMENTS_CDC"}) {
            postgres.withEnv(user + "_PASSWORD", PASSWORD);
        }
        return postgres;
    }

    public static String url(String database) {
        return url(SERVER, database);
    }

    public static String url(PostgreSQLContainer server, String database) {
        return "jdbc:postgresql://" + server.getHost() + ":" + server.getMappedPort(5432) + "/" + database;
    }

    /** As the administrator: whoever opens psql. */
    public static Connection admin(String database) throws SQLException {
        return DriverManager.getConnection(url(database), "postgres", "postgres");
    }

    /** A payments database of a test's own. */
    public static String newDatabase(String name) throws SQLException {
        try (var admin = admin("postgres"); var statement = admin.createStatement()) {
            statement.execute("CREATE DATABASE " + name + " OWNER payments");
        }
        return url(name);
    }
}
