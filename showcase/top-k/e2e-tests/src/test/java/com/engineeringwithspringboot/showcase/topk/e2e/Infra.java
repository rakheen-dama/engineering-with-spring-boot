package com.engineeringwithspringboot.showcase.topk.e2e;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/** compose.yaml's infrastructure, with its images, script, users and memory limits. */
final class Infra implements AutoCloseable {

    private static final String SECRET = "e2e-secret-0123456789";

    private final PostgreSQLContainer postgres = limited(new PostgreSQLContainer(
            DockerImageName.parse("timescale/timescaledb:2.32.2-pg18").asCompatibleSubstituteFor("postgres"))
            .withDatabaseName("postgres").withUsername("postgres").withPassword(SECRET)
            .withCommand("postgres", "-c", "max_connections=60")
            .withEnv("TIMESCALEDB_TELEMETRY", "off").withEnv("COUNTER_DB_PASSWORD", SECRET).withEnv("DESKS_DB_PASSWORD", SECRET)
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../postgres/init.sh"), 0755), "/docker-entrypoint-initdb.d/zz-init.sh"), 512);

    /** 4.2.2 and no later one, for now: PLAN.md, "What the risk checks said". */
    private final KafkaContainer kafka = limited(new KafkaContainer("apache/kafka:4.2.2")
            .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false")
            .withEnv("KAFKA_TRANSACTION_ABORT_TIMED_OUT_TRANSACTION_CLEANUP_INTERVAL_MS", "2000")
            .withEnv("KAFKA_HEAP_OPTS", "-Xmx384m -Xms384m"), 768);

    private final GenericContainer<?> redis = limited(new GenericContainer<>("redis:8.12.1-alpine")
            .withCommand("redis-server", "--save", "", "--appendonly", "no", "--maxmemory", "96mb", "--maxmemory-policy", "noeviction",
                    "--user", "default", "off", "--user", "titles", "on", ">" + SECRET, "~top:*", "+@all", "-@admin", "-@dangerous")
            .withExposedPorts(6379), 128);

    void start() {
        Startables.deepStart(List.of(postgres, kafka, redis)).join();
    }

    /** What compose.yaml tells the services about it. */
    Map<String, String> environment() {
        var server = "jdbc:postgresql://" + postgres.getHost() + ":" + postgres.getMappedPort(5432) + "/";
        return Map.of("COUNTER_DB_URLS", IntStream.range(0, 4).mapToObj(shard -> server + "loans_" + shard).collect(Collectors.joining(",")),
                "COUNTER_DB_PASSWORD", SECRET,
                "DESKS_DB_URL", server + "desks",
                "DESKS_DB_PASSWORD", SECRET,
                "KAFKA_BOOTSTRAP_SERVERS", kafka.getBootstrapServers(),
                "REDIS_HOST", redis.getHost(),
                "REDIS_PORT", String.valueOf(redis.getMappedPort(6379)),
                "TITLES_REDIS_PASSWORD", SECRET);
    }

    private static <C extends GenericContainer<?>> C limited(C container, int megabytes) {
        container.withCreateContainerCmdModifier(command ->
                command.getHostConfig().withMemory(megabytes * 1024L * 1024).withNanoCPUs(1_000_000_000L));
        return container;
    }

    @Override
    public void close() {
        List.of(kafka, postgres, redis).parallelStream().forEach(GenericContainer::stop);
    }
}
