package com.engineeringwithspringboot.showcase.strava.activity.support;

import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import org.testcontainers.containers.ExecConfig;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

/** Compose's storage, prepared by compose's own script, so activity-service has its own key and no more rights than that. */
public final class StorageServer {

    public static final String SECRET = "test-activity-storage-secret";
    private static final String ADMIN = "test-storage-admin-secret";
    private static final int PORT = Containers.freePort();
    private static final GenericContainer<?> STORAGE = new GenericContainer<>("rustfs/rustfs:1.0.7")
            .withExposedPorts(9000).withCreateContainerCmdModifier(Containers.limits(512, PORT, 9000))
            .withEnv(Map.of("RUSTFS_ACCESS_KEY", "storage-admin", "RUSTFS_SECRET_KEY", ADMIN,
                    "RUSTFS_CONSOLE_ENABLE", "false", "RUSTFS_OBS_LOG_DIRECTORY", ""))
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../storage-setup/setup.sh"), 0755), "/setup.sh")
            .waitingFor(Wait.forHttp("/health/ready").forPort(9000).forStatusCode(200));

    static {
        STORAGE.start();
        try {
            var result = STORAGE.execInContainer(ExecConfig.builder().command(new String[] {"sh", "/setup.sh"}).envVars(Map.of(
                    "STORAGE_URL", "http://localhost:9000", "BUCKET", "routes", "STORAGE_ADMIN_SECRET", ADMIN,
                    "ACTIVITY_STORAGE_SECRET", SECRET)).build());
            if (result.getExitCode() != 0) {
                throw new IllegalStateException(result.getStdout() + result.getStderr());
            }
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private StorageServer() {
    }

    public static int port() {
        return PORT;
    }

    /** Every object there is, as the administrator lists them. */
    public static List<String> keys() {
        try {
            var list = STORAGE.execInContainer("curl", "-s", "--max-time", "10", "--aws-sigv4", "aws:amz:us-east-1:s3",
                    "--user", "storage-admin:" + ADMIN, "http://localhost:9000/routes?list-type=2").getStdout();
            return Pattern.compile("<Key>([^<]+)</Key>").matcher(list).results().map((MatchResult key) -> key.group(1)).toList();
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Something else in place of an object, as if storage had damaged it. */
    public static void damage(String key) {
        try {
            var result = STORAGE.execInContainer("curl", "-sf", "--max-time", "10", "--aws-sigv4", "aws:amz:us-east-1:s3", "--user",
                    "storage-admin:" + ADMIN, "-X", "PUT", "--data-binary", "damaged", "http://localhost:9000/routes/" + key);
            if (result.getExitCode() != 0) {
                throw new IllegalStateException(result.getStdout() + result.getStderr());
            }
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    /** It stands still: connections stay open, and nobody answers. It goes on whatever the test does. */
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

    private static void awaitReady() {
        try (var http = HttpClient.newHttpClient()) {
            await().atMost(Duration.ofSeconds(60)).ignoreExceptions().until(() -> http.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + PORT + "/health/ready")).timeout(Duration.ofSeconds(5)).build(),
                    HttpResponse.BodyHandlers.discarding()).statusCode() == 200);
        }
    }
}
