package com.engineeringwithspringboot.showcase.youtube.video.support;

import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.testcontainers.containers.ExecConfig;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.utility.MountableFile;

/**
 * Compose's storage, prepared by compose's own script, so video-service has its own key and no more rights than that;
 * and compose's edge in front of it: the upload door and the watching address. Its events go to something that says 204.
 */
public final class StorageServer {

    public static final String SECRET = "test-video-storage-secret";
    public static final String EDGE_SECRET = "test-edge-secret-0123456789abcdef";
    private static final String ADMIN = "test-storage-admin-secret";
    private static final String PROCESSING = "test-processing-storage-secret";
    private static final String TO_STORAGE = "test-edge-storage-secret";

    private static final Network NETWORK = Network.newNetwork();
    private static final int PORT = Containers.freePort();
    private static final GenericContainer<?> EVENTS = new GenericContainer<>("nginx:1.30.9-alpine")
            .withCreateContainerCmdModifier(Containers.limits(32))
            .withNetwork(NETWORK).withNetworkAliases("storage-events")
            .withCopyToContainer(Transferable.of("server { listen 8080; location / { return 204; } }"),
                    "/etc/nginx/conf.d/default.conf")
            .withExposedPorts(8080).waitingFor(Wait.forListeningPort());
    private static final GenericContainer<?> STORAGE = new GenericContainer<>("rustfs/rustfs:1.0.7")
            .withExposedPorts(9000).withCreateContainerCmdModifier(Containers.limits(512, PORT, 9000))
            .withNetwork(NETWORK).withNetworkAliases("rustfs")
            .withEnv(Map.of("RUSTFS_ACCESS_KEY", "storage-admin", "RUSTFS_SECRET_KEY", ADMIN,
                    "RUSTFS_CONSOLE_ENABLE", "false", "RUSTFS_OBS_LOG_DIRECTORY", "", "RUSTFS_NOTIFY_ENABLE", "true",
                    "RUSTFS_NOTIFY_WEBHOOK_ENABLE_PROCESSING", "on",
                    "RUSTFS_NOTIFY_WEBHOOK_ENDPOINT_PROCESSING", "http://storage-events:8080/storage-events",
                    "RUSTFS_NOTIFY_WEBHOOK_AUTH_TOKEN_PROCESSING", "test-events-token",
                    "RUSTFS_NOTIFY_WEBHOOK_QUEUE_DIR_PROCESSING", "/data/.events",
                    "RUSTFS_OUTBOUND_ALLOW_ORIGINS", "http://storage-events:8080"))
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../storage-setup/setup.sh"), 0755), "/setup.sh")
            .waitingFor(Wait.forHttp("/health/ready").forPort(9000).forStatusCode(200));
    private static final GenericContainer<?> EDGE = new GenericContainer<>("nginx:1.30.9-alpine")
            .withCreateContainerCmdModifier(Containers.limits(64))
            .withNetwork(NETWORK)
            .withEnv("EDGE_SECRET", EDGE_SECRET).withEnv("EDGE_STORAGE_SECRET", TO_STORAGE)
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../edge/nginx.conf")), "/etc/nginx/nginx.conf")
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../edge/default.conf.template")),
                    "/etc/nginx/templates/default.conf.template")
            .withExposedPorts(8080, 8081).waitingFor(Wait.forListeningPort());

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    static {
        EVENTS.start();
        STORAGE.start();
        prepare();
        EDGE.start();
    }

    private StorageServer() {
    }

    private static void prepare() {
        try {
            var result = STORAGE.execInContainer(ExecConfig.builder().command(new String[] {"sh", "/setup.sh"}).envVars(Map.of(
                    "STORAGE_URL", "http://localhost:9000", "BUCKET", "clips", "STORAGE_ADMIN_SECRET", ADMIN,
                    "VIDEO_STORAGE_SECRET", SECRET, "PROCESSING_STORAGE_SECRET", PROCESSING,
                    "EDGE_STORAGE_SECRET", TO_STORAGE,
                    "EVENTS_TARGET_ARN", "arn:rustfs:sqs:us-east-1:processing:webhook")).build());
            if (result.getExitCode() != 0) {
                throw new IllegalStateException(result.getStdout() + result.getStderr());
            }
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String url() {
        return "http://127.0.0.1:" + PORT;
    }

    /** The upload door, as a maker's browser reaches it. */
    public static String door() {
        return "http://localhost:" + EDGE.getMappedPort(8081);
    }

    /** Where clips are watched from. */
    public static String edge() {
        return "http://localhost:" + EDGE.getMappedPort(8080);
    }

    /** The bytes of the uploaded file as the administrator sees it, or -1. */
    public static long fileSize(UUID clip) {
        var answer = asAdmin("-I", "/clips/uploads/" + clip);
        if (!answer.startsWith("HTTP/1.1 200")) {
            return -1;
        }
        return answer.lines().filter(line -> line.toLowerCase().startsWith("content-length:"))
                .mapToLong(line -> Long.parseLong(line.substring(15).trim())).findFirst().orElseThrow();
    }

    /** Whether storage still has an upload for this clip that is neither finished nor aborted. */
    public static boolean hasOpenUpload(UUID clip) {
        return asAdmin("-X", "GET", "/clips?uploads=&prefix=uploads%2F" + clip).contains("<UploadId>");
    }

    /** How many uploads storage has that are neither finished nor aborted. */
    public static int openUploads() {
        return asAdmin("-X", "GET", "/clips?uploads=").split("<UploadId>", -1).length - 1;
    }

    /** As processing-service does when it publishes. */
    public static void publish(UUID clip, String file, String content) {
        curl("processing-service:" + PROCESSING, "-X", "PUT", "--data-binary", content, "/clips/media/" + clip + "/" + file);
    }

    private static String asAdmin(String... arguments) {
        return curl("storage-admin:" + ADMIN, arguments);
    }

    private static String curl(String user, String... arguments) {
        var command = new ArrayList<>(List.of("curl", "-s", "--max-time", "10", "--aws-sigv4",
                "aws:amz:us-east-1:s3", "--user", user));
        command.addAll(List.of(arguments).subList(0, arguments.length - 1));
        command.add("http://localhost:9000" + arguments[arguments.length - 1]);
        try {
            return STORAGE.execInContainer(command.toArray(String[]::new)).getStdout();
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    /** It stands still, and goes on whatever the test does. */
    public static void whilePaused(Runnable test) {
        Containers.pause(STORAGE);
        try {
            test.run();
        } finally {
            Containers.goOn(STORAGE);
            awaitReady();
        }
    }

    /** Killed with SIGKILL, and started again whatever the test does. */
    public static void whileGone(Runnable test) {
        Containers.kill(STORAGE);
        try {
            test.run();
        } finally {
            Containers.start(STORAGE);
            awaitReady();
        }
    }

    /** Storage answers, and the edge has found it again: it asks for the address every 5 s. */
    private static void awaitReady() {
        await().atMost(Duration.ofSeconds(60)).ignoreExceptions().until(() -> status("GET", url() + "/health/ready") == 200);
        var part = door() + "/clips/uploads/" + UUID.randomUUID() + "?partNumber=1&uploadId=x&X-Amz-Signature=x";
        await().atMost(Duration.ofSeconds(30)).ignoreExceptions().until(() -> status("PUT", part) < 500);
    }

    private static int status(String method, String address) throws IOException, InterruptedException {
        return HTTP.send(HttpRequest.newBuilder(URI.create(address)).timeout(Duration.ofSeconds(5))
                .method(method, HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }
}
