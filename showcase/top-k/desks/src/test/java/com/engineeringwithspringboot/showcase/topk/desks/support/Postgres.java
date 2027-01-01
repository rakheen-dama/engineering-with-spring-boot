package com.engineeringwithspringboot.showcase.topk.desks.support;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;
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
            .withCommand("postgres", "-c", "max_connections=200", "-c", "fsync=off")
            .withEnv("TIMESCALEDB_TELEMETRY", "off")
            .withEnv("COUNTER_DB_PASSWORD", PASSWORD).withEnv("DESKS_DB_PASSWORD", PASSWORD)
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../postgres/init.sh"), 0755),
                    "/docker-entrypoint-initdb.d/zz-init.sh");

    private static final AtomicInteger DATABASES = new AtomicInteger();

    static {
        SERVER.start();
    }

    private Postgres() {
    }

    /** A database of its own, like the one that init.sh makes for the desks. Its name. */
    public static String fresh() {
        var name = "desks_" + DATABASES.incrementAndGet();
        admin("CREATE DATABASE " + name + " OWNER desks TEMPLATE template0", "REVOKE CONNECT, TEMPORARY ON DATABASE " + name + " FROM PUBLIC");
        return name;
    }

    /** As if Postgres had gone, for one database: nobody gets in, and whoever was in is out. */
    public static void close(String database) {
        admin("ALTER DATABASE " + database + " ALLOW_CONNECTIONS false",
                "SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = '" + database + "'");
    }

    public static void open(String database) {
        admin("ALTER DATABASE " + database + " ALLOW_CONNECTIONS true");
    }

    private static void admin(String... statements) {
        try (var connection = as("postgres", "postgres", "postgres"); var statement = connection.createStatement()) {
            for (var sql : statements) {
                statement.execute(sql);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String url(String database) {
        return "jdbc:postgresql://" + SERVER.getHost() + ":" + SERVER.getMappedPort(5432) + "/" + database;
    }

    public static Connection as(String user, String password, String database) throws SQLException {
        return DriverManager.getConnection(url(database), user, password);
    }
}
