package com.engineeringwithspringboot.showcase.youtube.e2e;

import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.startupcheck.OneShotStartupCheckStrategy;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * compose.yaml's infrastructure with its images, files, names and memory limits: Postgres, Redis, Temporal, and storage with its
 * setup, its event relay and the edge. The services run on this machine, so the relay sends storage's events there, as it
 * does under {@code run.sh infra}.
 */
final class Infra implements AutoCloseable {

    private static final String SECRET = "e2e-secret-0123456789";
    private static final String STORAGE = "rustfs/rustfs:1.0.7";
    private static final String NGINX = "nginx:1.30.9-alpine";

    private final Network network = Network.newNetwork();

    private final PostgreSQLContainer postgres = limited(new PostgreSQLContainer("postgres:18.7-alpine")
            .withDatabaseName("postgres").withUsername("postgres").withPassword(SECRET)
            .withEnv("VIDEO_DB_PASSWORD", SECRET)
            .withCopyFileToContainer(file("postgres/init.sh", 0755), "/docker-entrypoint-initdb.d/init.sh"), 384);

    private final GenericContainer<?> redis = limited(new GenericContainer<>("redis:8.12.1-alpine")
            .withCommand("redis-server", "--requirepass", SECRET, "--save", "", "--appendonly", "no",
                    "--maxmemory", "48mb", "--maxmemory-policy", "volatile-lru")
            .withExposedPorts(6379), 96);

    private final GenericContainer<?> temporal = limited(new GenericContainer<>("temporalio/temporal:1.10.1")
            .withCommand("server", "start-dev", "--ip", "0.0.0.0", "--headless")
            .withExposedPorts(7233)
            .waitingFor(Wait.forSuccessfulCommand("temporal operator cluster health --address localhost:7233")), 384);

    private final GenericContainer<?> relay;
    private final GenericContainer<?> storage;
    private final GenericContainer<?> edge;

    /** @param processingPort where processing-service will listen on this machine */
    Infra(int processingPort) {
        relay = limited(new GenericContainer<>(NGINX).withNetwork(network).withNetworkAliases("storage-events")
                .withEnv("PROCESSING_ADDRESS", "host.docker.internal:" + processingPort)
                .withCopyFileToContainer(file("storage-events/nginx.conf.template", 0644),
                        "/etc/nginx/templates/default.conf.template")
                .withExposedPorts(8080), 32);

        storage = limited(new GenericContainer<>(STORAGE).withNetwork(network).withNetworkAliases("rustfs")
                .dependsOn(relay)                                   // it looks for its event target once, when it starts
                .withEnv("RUSTFS_ACCESS_KEY", "storage-admin").withEnv("RUSTFS_SECRET_KEY", SECRET)
                .withEnv("RUSTFS_CONSOLE_ENABLE", "false").withEnv("RUSTFS_OBS_LOG_DIRECTORY", "")
                .withEnv("RUSTFS_NOTIFY_ENABLE", "true")
                .withEnv("RUSTFS_NOTIFY_WEBHOOK_ENABLE_PROCESSING", "on")
                .withEnv("RUSTFS_NOTIFY_WEBHOOK_ENDPOINT_PROCESSING", "http://storage-events:8080/storage-events")
                .withEnv("RUSTFS_NOTIFY_WEBHOOK_AUTH_TOKEN_PROCESSING", SECRET)
                .withEnv("RUSTFS_NOTIFY_WEBHOOK_QUEUE_DIR_PROCESSING", "/data/.events")
                .withEnv("RUSTFS_OUTBOUND_ALLOW_ORIGINS", "http://storage-events:8080")
                .withExposedPorts(9000)
                .waitingFor(Wait.forHttp("/health/ready").forPort(9000)), 384);

        var setup = limited(new GenericContainer<>(STORAGE).withNetwork(network)
                .dependsOn(storage)
                .withCreateContainerCmdModifier(command -> command.withEntrypoint("/bin/sh", "/setup.sh").withCmd(List.of()))
                .withCopyFileToContainer(file("storage-setup/setup.sh", 0755), "/setup.sh")
                .withEnv("STORAGE_URL", "http://rustfs:9000").withEnv("BUCKET", "clips")
                .withEnv("EVENTS_TARGET_ARN", "arn:rustfs:sqs:us-east-1:processing:webhook")
                .withEnv("STORAGE_ADMIN_SECRET", SECRET).withEnv("VIDEO_STORAGE_SECRET", SECRET)
                .withEnv("PROCESSING_STORAGE_SECRET", SECRET).withEnv("EDGE_STORAGE_SECRET", SECRET)
                .withStartupCheckStrategy(new OneShotStartupCheckStrategy().withTimeout(Duration.ofMinutes(1))), 64);

        edge = limited(new GenericContainer<>(NGINX).withNetwork(network)
                .dependsOn(setup)
                .withEnv("EDGE_SECRET", SECRET).withEnv("EDGE_STORAGE_SECRET", SECRET)
                .withCopyFileToContainer(file("edge/nginx.conf", 0644), "/etc/nginx/nginx.conf")
                .withCopyFileToContainer(file("edge/default.conf.template", 0644), "/etc/nginx/templates/default.conf.template")
                .withExposedPorts(8080, 8081), 64);
    }

    Infra start() {
        Startables.deepStart(postgres, redis, temporal, edge).join();
        return this;
    }

    /** What compose.yaml tells the services about it. */
    Map<String, String> environment() {
        var env = new HashMap<String, String>();
        env.put("VIDEO_DB_URL", "jdbc:postgresql://" + address(postgres, 5432) + "/videos");
        env.put("VIDEO_DB_PASSWORD", SECRET);
        env.put("REDIS_HOST", redis.getHost());
        env.put("REDIS_PORT", String.valueOf(redis.getMappedPort(6379)));
        env.put("REDIS_PASSWORD", SECRET);
        env.put("TEMPORAL_ADDRESS", address(temporal, 7233));
        env.put("STORAGE_URL", "http://" + address(storage, 9000));
        env.put("VIDEO_STORAGE_SECRET", SECRET);
        env.put("PROCESSING_STORAGE_SECRET", SECRET);
        env.put("STORAGE_EVENTS_TOKEN", SECRET);
        env.put("EDGE_SECRET", SECRET);
        env.put("WATCH_BASE_URL", "http://" + address(edge, 8080));
        env.put("UPLOAD_BASE_URL", "http://" + address(edge, 8081));
        return env;
    }

    private static String address(GenericContainer<?> container, int port) {
        return container.getHost() + ":" + container.getMappedPort(port);
    }

    private static MountableFile file(String path, int mode) {
        return MountableFile.forHostPath(Path.of("..").resolve(path), mode);
    }

    private static <C extends GenericContainer<?>> C limited(C container, int megabytes) {
        container.withCreateContainerCmdModifier(command ->
                command.getHostConfig().withMemory(megabytes * 1024L * 1024).withNanoCPUs(1_000_000_000L));
        return container;
    }

    @Override
    public void close() {
        Stream.of(edge, storage, relay, temporal, redis, postgres).parallel().forEach(GenericContainer::stop);
        network.close();
    }
}
