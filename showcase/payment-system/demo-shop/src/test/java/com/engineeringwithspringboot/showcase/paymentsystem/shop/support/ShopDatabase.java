package com.engineeringwithspringboot.showcase.paymentsystem.shop.support;

import java.nio.file.Path;
import java.util.Map;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/** Postgres as compose starts it, with the users and rights of its init script. */
public final class ShopDatabase {

    public static final String PASSWORD = "test-password";

    private ShopDatabase() {
    }

    public static PostgreSQLContainer start() {
        var postgres = new PostgreSQLContainer("postgres:18.7-alpine")
                .withDatabaseName("postgres").withUsername("postgres").withPassword("postgres")
                .withEnv(Map.of("PAYMENTS_DB_PASSWORD", PASSWORD, "VAULT_DB_PASSWORD", PASSWORD,
                        "RECONCILIATION_DB_PASSWORD", PASSWORD, "WEBHOOKS_DB_PASSWORD", PASSWORD,
                        "CARDNETWORK_DB_PASSWORD", PASSWORD, "SHOP_DB_PASSWORD", PASSWORD,
                        "PAYMENTS_CDC_PASSWORD", PASSWORD))
                .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../postgres/init.sh"), 0755),
                        "/docker-entrypoint-initdb.d/init.sh");
        postgres.start();               // Testcontainers removes it when the JVM ends
        return postgres;
    }

    public static String url(PostgreSQLContainer postgres) {
        return "jdbc:postgresql://" + postgres.getHost() + ":" + postgres.getMappedPort(5432) + "/shop";
    }
}
