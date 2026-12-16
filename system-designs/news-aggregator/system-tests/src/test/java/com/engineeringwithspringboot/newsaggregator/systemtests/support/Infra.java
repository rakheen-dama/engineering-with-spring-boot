package com.engineeringwithspringboot.newsaggregator.systemtests.support;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * The design's infrastructure, started once per test JVM, with compose.yaml's images: one Postgres (the compose
 * project's init script makes a user and a database per service), one Kafka, Redis as a primary and two replicas,
 * RustFS, and the edge cache in front of it. Each {@link SystemUnderTest} gets its own databases, topics, Redis key
 * prefix and bucket on them.
 */
public final class Infra {

    static final Network NETWORK = Network.newNetwork();

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine")
            .withDatabaseName("postgres").withUsername("postgres").withPassword("postgres")
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../postgres/init.sql")),
                    "/docker-entrypoint-initdb.d/init.sql")
            .withCommand("postgres", "-c", "max_connections=200");

    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.4.0");

    static final GenericContainer<?> REDIS_PRIMARY = redis("redis-primary");
    static final GenericContainer<?> REDIS_REPLICA_1 = replica("redis-replica-1");
    static final GenericContainer<?> REDIS_REPLICA_2 = replica("redis-replica-2");

    static final GenericContainer<?> RUSTFS = new GenericContainer<>("rustfs/rustfs:1.0.7")
            .withNetwork(NETWORK).withNetworkAliases("rustfs")
            .withExposedPorts(9000)
            .withEnv("RUSTFS_ACCESS_KEY", "rustfsadmin").withEnv("RUSTFS_SECRET_KEY", "rustfsadmin")
            .withEnv("RUSTFS_CONSOLE_ENABLE", "false")
            .waitingFor(Wait.forHttp("/health/ready").forPort(9000).forStatusCode(200));

    static final GenericContainer<?> EDGE = new GenericContainer<>("nginx:1.30.9-alpine")
            .withNetwork(NETWORK)
            .withExposedPorts(80)
            .withEnv("ORIGIN", "rustfs:9000")
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../edge/default.conf.template")),
                    "/etc/nginx/templates/default.conf.template")
            .dependsOn(RUSTFS)
            .waitingFor(Wait.forListeningPort());

    static {
        REDIS_REPLICA_1.dependsOn(REDIS_PRIMARY);
        REDIS_REPLICA_2.dependsOn(REDIS_PRIMARY);
        Startables.deepStart(POSTGRES, KAFKA, REDIS_PRIMARY, REDIS_REPLICA_1, REDIS_REPLICA_2, RUSTFS, EDGE).join();
    }

    private Infra() {
    }

    private static GenericContainer<?> redis(String alias) {
        return new GenericContainer<>("redis:8.12.1-alpine")
                .withNetwork(NETWORK).withNetworkAliases(alias)
                .withExposedPorts(6379)
                .withCommand(redisArgs())
                .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*", 1));
    }

    /** A replica of redis-primary, ready once its first sync with the primary finished (not merely listening). */
    private static GenericContainer<?> replica(String alias) {
        return redis(alias).withCommand(redisArgs("--replicaof", "redis-primary", "6379"))
                .waitingFor(Wait.forLogMessage(".*MASTER <-> REPLICA sync: Finished with success.*", 1));
    }

    private static String[] redisArgs(String... more) {
        var args = new java.util.ArrayList<>(List.of("redis-server", "--save", "", "--appendonly", "no"));
        args.addAll(List.of(more));
        return args.toArray(String[]::new);
    }

    static String jdbcUrl(String database) {
        return "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/" + database;
    }

    static String kafka() {
        return KAFKA.getBootstrapServers();
    }

    static Connection superuser() throws SQLException {
        return DriverManager.getConnection(jdbcUrl("postgres"), "postgres", "postgres");
    }

    /** The Redis nodes as feed-service sees them: the primary first, then the replicas. */
    public static List<String> redisNodes() {
        return List.of(redisUri(REDIS_PRIMARY), redisUri(REDIS_REPLICA_1), redisUri(REDIS_REPLICA_2));
    }

    static String redisUri(GenericContainer<?> redis) {
        return "redis://" + redis.getHost() + ":" + redis.getMappedPort(6379);
    }

    static String rustfs() {
        return "http://" + RUSTFS.getHost() + ":" + RUSTFS.getMappedPort(9000);
    }

    /** The edge cache, as a reader's browser reaches it. */
    public static String edge() {
        return "http://" + EDGE.getHost() + ":" + EDGE.getMappedPort(80);
    }
}
