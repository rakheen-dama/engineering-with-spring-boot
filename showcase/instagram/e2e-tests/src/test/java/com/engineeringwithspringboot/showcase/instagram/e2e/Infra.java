package com.engineeringwithspringboot.showcase.instagram.e2e;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.BindMode;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.startupcheck.OneShotStartupCheckStrategy;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.utility.MountableFile;

/**
 * compose.yaml's infrastructure with its images, files, users and memory limits: DynamoDB, the queues, three Redis servers, Temporal,
 * and storage with its setup, its event relay and the edge. The services run on this machine, so the relay sends storage's events
 * there, as it does under {@code run.sh infra}.
 */
final class Infra implements AutoCloseable {

    private static final String SECRET = "e2e-secret-0123456789";
    private static final String STORAGE = "rustfs/rustfs:1.0.7";
    private static final String NGINX = "nginx:1.30.9-alpine";
    private static final Path FOLDER = Path.of("build", "e2e").toAbsolutePath();

    private final Network network = Network.newNetwork();

    private final GenericContainer<?> dynamodb = limited(new GenericContainer<>("amazon/dynamodb-local:3.3.2")
            .withCommand("-Xmx256m", "-jar", "DynamoDBLocal.jar", "-dbPath", "/var/tmp", "-disableTelemetry")
            .withExposedPorts(8000), 768);

    private final GenericContainer<?> sqs = limited(new GenericContainer<>("softwaremill/elasticmq-native:1.7.1")
            .withCopyFileToContainer(file("sqs/elasticmq.conf", 0644), "/opt/elasticmq.conf")
            .withTmpFs(Map.of("/data", "rw"))
            .withExposedPorts(9324), 128);

    private final List<GenericContainer<?>> redis = IntStream.range(0, 3).<GenericContainer<?>>mapToObj(copy ->
            limited(new GenericContainer<>("redis:8.12.1-alpine")
                    .withCommand("redis-server", "--save", "", "--appendonly", "no", "--maxmemory", "32mb", "--maxmemory-policy", "allkeys-lru",
                            "--user", "default", "off",
                            "--user", "post", "on", ">" + SECRET, "~post:*", "+@all", "-@admin", "-@dangerous")
                    .withExposedPorts(6379), 64)).toList();

    private final GenericContainer<?> temporal = limited(new GenericContainer<>("temporalio/temporal:1.10.1")
            .withCommand("server", "start-dev", "--ip", "0.0.0.0", "--headless")
            .withExposedPorts(7233)
            .waitingFor(Wait.forSuccessfulCommand("temporal operator cluster health --address localhost:7233")), 384);

    /**
     * ffmpeg as processing-service's image has it, in a container that waits to be asked ({@link #tool}). This machine's may be another
     * one: Homebrew's can't write WebP.
     */
    private final GenericContainer<?> ffmpeg = limited(new GenericContainer<>(new ImageFromDockerfile("halfstop-media-e2e", false)
            .withFileFromPath("Dockerfile", Path.of("../processing-service/Dockerfile")).withTarget("media"))
            .withCreateContainerCmdModifier(command -> command.withEntrypoint("sleep", "infinity").withCmd(List.of()))
            .withFileSystemBind(workFolder().toString(), workFolder().toString(), BindMode.READ_WRITE)
            .withNetworkMode("none"), 768);

    private final GenericContainer<?> relay;
    private final GenericContainer<?> storage;
    private final GenericContainer<?> edge;

    /** @param processingPort where processing-service will listen on this machine */
    Infra(int processingPort) {
        relay = limited(new GenericContainer<>(NGINX).withNetwork(network).withNetworkAliases("storage-events")
                .withEnv("PROCESSING_ADDRESS", "host.docker.internal:" + processingPort)
                .withCopyFileToContainer(file("storage-events/nginx.conf.template", 0644), "/etc/nginx/templates/default.conf.template")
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
                .withEnv("STORAGE_URL", "http://rustfs:9000").withEnv("BUCKET", "halfstop")
                .withEnv("EVENTS_TARGET_ARN", "arn:rustfs:sqs:us-east-1:processing:webhook")
                .withEnv("STORAGE_ADMIN_SECRET", SECRET).withEnv("POST_STORAGE_SECRET", SECRET)
                .withEnv("PROCESSING_STORAGE_SECRET", SECRET).withEnv("EDGE_STORAGE_SECRET", SECRET)
                .withStartupCheckStrategy(new OneShotStartupCheckStrategy().withTimeout(Duration.ofMinutes(1))), 64);

        edge = limited(new GenericContainer<>(NGINX).withNetwork(network)
                .dependsOn(setup)
                .withEnv("EDGE_STORAGE_SECRET", SECRET)
                .withCopyFileToContainer(file("edge/nginx.conf", 0644), "/etc/nginx/nginx.conf")
                .withCopyFileToContainer(file("edge/default.conf.template", 0644), "/etc/nginx/templates/default.conf.template")
                .withExposedPorts(8080, 8081), 256);
    }

    void start() {
        Startables.deepStart(Stream.concat(Stream.of(dynamodb, sqs, temporal, ffmpeg, edge), redis.stream())).join();
    }

    /** Only the edge, and storage behind it. */
    void startEdge() {
        Startables.deepStart(edge).join();
    }

    String mediaUrl() {
        return "http://" + address(edge, 8080);
    }

    /** Puts a file below {@code media/}, as processing-service does, without asking the edge for it. */
    void publish(String file, String type, String content) {
        try {
            var said = storage.execInContainer("curl", "-sS", "--fail-with-body", "--aws-sigv4", "aws:amz:us-east-1:s3",
                    "--user", "processing-service:" + SECRET, "-X", "PUT", "-H", "Content-Type: " + type,
                    "-H", "Cache-Control: public, max-age=31536000, immutable", "--data-binary", content,
                    "http://localhost:9000/halfstop/media/" + file);
            if (said.getExitCode() != 0) {
                throw new IllegalStateException(said.getStdout() + said.getStderr());
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** What compose.yaml tells the services about it. */
    Map<String, String> environment() {
        var env = new HashMap<String, String>();
        env.put("DYNAMODB_URL", "http://" + address(dynamodb, 8000));
        env.put("SQS_URL", "http://" + address(sqs, 9324));
        env.put("REDIS_NODES", redis.stream().map(node -> address(node, 6379)).collect(Collectors.joining(",")));
        env.put("POST_REDIS_PASSWORD", SECRET);
        env.put("TEMPORAL_ADDRESS", address(temporal, 7233));
        env.put("STORAGE_URL", "http://" + address(storage, 9000));
        env.put("POST_STORAGE_SECRET", SECRET);
        env.put("PROCESSING_STORAGE_SECRET", SECRET);
        env.put("STORAGE_EVENTS_TOKEN", SECRET);
        env.put("MEDIA_BASE_URL", mediaUrl());
        env.put("UPLOAD_BASE_URL", "http://" + address(edge, 8081));
        env.put("WORK_DIR", workFolder().toString());
        env.put("FFMPEG", tool("ffmpeg"));
        env.put("FFPROBE", tool("ffprobe"));
        env.put("PRLIMIT", "");                                     // the container's limits stand in for these two
        env.put("CHOOM", "");
        return env;
    }

    /** At the same path in ffmpeg's container. */
    private static Path workFolder() {
        try {
            return Files.createDirectories(FOLDER.resolve("work"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A script in the tool's place, which has the one in the container do it. It is started with an empty environment. */
    private String tool(String name) {
        var docker = Stream.of(System.getenv("PATH").split(":")).map(folder -> Path.of(folder, "docker"))
                .filter(Files::isExecutable).findFirst().orElseThrow(() -> new IllegalStateException("docker isn't on the PATH"));
        var host = DockerClientFactory.instance().getTransportConfig().getDockerHost();
        try {
            var script = Files.writeString(FOLDER.resolve(name), """
                    #!/bin/sh
                    exec '%s' --host '%s' exec %s /usr/bin/%s "$@"
                    """.formatted(docker, host, ffmpeg.getContainerId(), name));
            Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwxr-xr-x"));
            return script.toString();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String address(GenericContainer<?> container, int port) {
        return "127.0.0.1:" + container.getMappedPort(port);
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
        Stream.concat(Stream.of(edge, storage, relay, ffmpeg, temporal, sqs, dynamodb), redis.stream()).parallel().forEach(GenericContainer::stop);
        network.close();
    }
}
