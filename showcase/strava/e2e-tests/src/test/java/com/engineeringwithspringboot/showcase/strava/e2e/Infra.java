package com.engineeringwithspringboot.showcase.strava.e2e;

import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.startupcheck.OneShotStartupCheckStrategy;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * compose.yaml's infrastructure with its images, scripts, users and memory limits: Postgres, Kafka, Redis, and storage with its
 * setup.
 */
final class Infra implements AutoCloseable {

    private static final String SECRET = "e2e-secret-0123456789";
    private static final String STORAGE = "rustfs/rustfs:1.0.7";

    private final Network network = Network.newNetwork();

    private final PostgreSQLContainer postgres = limited(new PostgreSQLContainer("postgres:18.7-alpine")
            .withDatabaseName("postgres").withUsername("postgres").withPassword(SECRET)
            .withEnv("ACTIVITY_DB_PASSWORD", SECRET).withEnv("LEADERBOARD_DB_PASSWORD", SECRET)
            .withCopyFileToContainer(file("postgres/init.sh"), "/docker-entrypoint-initdb.d/init.sh"), 512);

    private final KafkaContainer kafka = limited(new KafkaContainer("apache/kafka:4.4.0")
            .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false")
            .withEnv("KAFKA_HEAP_OPTS", "-Xmx384m -Xms384m"), 768);

    private final GenericContainer<?> redis = limited(new GenericContainer<>("redis:8.12.1-alpine")
            .withCommand("redis-server", "--save", "", "--appendonly", "no", "--maxmemory", "96mb", "--maxmemory-policy", "noeviction",
                    "--user", "default", "off",
                    "--user", "live", "on", ">" + SECRET, "~live:*", "+@all", "-@admin", "-@dangerous",
                    "--user", "leaderboard", "on", ">" + SECRET, "~board:*", "+@all", "-@admin", "-@dangerous")
            .withExposedPorts(6379), 128);

    private final GenericContainer<?> storage = limited(new GenericContainer<>(STORAGE)
            .withNetwork(network).withNetworkAliases("rustfs")
            .withEnv("RUSTFS_ACCESS_KEY", "storage-admin").withEnv("RUSTFS_SECRET_KEY", SECRET)
            .withEnv("RUSTFS_CONSOLE_ENABLE", "false").withEnv("RUSTFS_OBS_LOG_DIRECTORY", "")
            .withExposedPorts(9000)
            .waitingFor(Wait.forHttp("/health/ready").forPort(9000)), 384);

    private final GenericContainer<?> storageSetup = limited(new GenericContainer<>(STORAGE)
            .withNetwork(network).dependsOn(storage)
            .withCreateContainerCmdModifier(command -> command.withEntrypoint("/bin/sh", "/setup.sh").withCmd(List.of()))
            .withCopyFileToContainer(file("storage-setup/setup.sh"), "/setup.sh")
            .withEnv("STORAGE_URL", "http://rustfs:9000").withEnv("BUCKET", "routes")
            .withEnv("STORAGE_ADMIN_SECRET", SECRET).withEnv("ACTIVITY_STORAGE_SECRET", SECRET)
            .withStartupCheckStrategy(new OneShotStartupCheckStrategy().withTimeout(Duration.ofMinutes(1))), 64);

    void start() {
        Startables.deepStart(postgres, kafka, redis, storageSetup).join();
    }

    /** What compose.yaml tells the services about it. */
    Map<String, String> environment() {
        var env = new HashMap<String, String>();
        var databases = "jdbc:postgresql://" + postgres.getHost() + ":" + postgres.getMappedPort(5432) + "/";
        env.put("ACTIVITY_DB_URLS", IntStream.range(0, 4).mapToObj(shard -> databases + "activity_" + shard).collect(Collectors.joining(",")));
        env.put("ACTIVITY_DB_PASSWORD", SECRET);
        env.put("LEADERBOARD_DB_URL", databases + "leaderboard");
        env.put("LEADERBOARD_DB_PASSWORD", SECRET);
        env.put("KAFKA_BOOTSTRAP_SERVERS", kafka.getBootstrapServers());
        env.put("REDIS_HOST", redis.getHost());
        env.put("REDIS_PORT", String.valueOf(redis.getMappedPort(6379)));
        env.put("LIVE_REDIS_PASSWORD", SECRET);
        env.put("LEADERBOARD_REDIS_PASSWORD", SECRET);
        env.put("STORAGE_URL", "http://" + storage.getHost() + ":" + storage.getMappedPort(9000));
        env.put("ACTIVITY_STORAGE_SECRET", SECRET);
        return env;
    }

    private static MountableFile file(String path) {
        return MountableFile.forHostPath(Path.of("..").resolve(path), 0755);
    }

    private static <C extends GenericContainer<?>> C limited(C container, int megabytes) {
        container.withCreateContainerCmdModifier(command ->
                command.getHostConfig().withMemory(megabytes * 1024L * 1024).withNanoCPUs(1_000_000_000L));
        return container;
    }

    @Override
    public void close() {
        Stream.of(storageSetup, storage, redis, kafka, postgres).parallel().forEach(GenericContainer::stop);
        network.close();
    }
}
