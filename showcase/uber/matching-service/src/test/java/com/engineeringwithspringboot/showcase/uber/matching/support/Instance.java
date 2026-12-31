package com.engineeringwithspringboot.showcase.uber.matching.support;

import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.uber.matching.MatchingApplication;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** The service in a process of its own, so that it can be killed. Its log is in build/instances. */
public final class Instance implements AutoCloseable {

    private static final AtomicInteger COUNT = new AtomicInteger();
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private final int managementPort = Containers.freePort();
    private final Path log = Path.of("build", "instances", "instance-" + COUNT.incrementAndGet() + ".log");
    private final Process process;

    /** Starts it, and doesn't wait. */
    public Instance(World world) {
        // Without the tests' own classes: component scanning would find their configuration.
        var classes = Stream.of(System.getProperty("java.class.path").split(File.pathSeparator))
                .filter(entry -> !entry.endsWith("/java/test") && !entry.endsWith("/resources/test")).collect(Collectors.joining(File.pathSeparator));
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx256m",
                "-XX:TieredStopAtLevel=1", "--enable-native-access=ALL-UNNAMED", "-cp", classes, MatchingApplication.class.getName(),
                "--server.port=0", "--management.server.port=" + managementPort, "--management.server.address=127.0.0.1",
                "--management.tracing.export.enabled=false", "--LOG_FORMAT="));
        world.settings().forEach((name, value) -> command.add("--" + name + "=" + value));
        try {
            Files.createDirectories(log.getParent());
            process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public Instance awaitReady() {
        return awaitHealth("readiness");
    }

    public Instance awaitAlive() {
        return awaitHealth("liveness");
    }

    private Instance awaitHealth(String which) {
        await(which + ", see " + log).atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(100)).until(() -> isUp(which));
        return this;
    }

    public boolean isReady() {
        return isUp("readiness");
    }

    private boolean isUp(String which) {
        try {
            return HTTP.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + managementPort + "/actuator/health/" + which))
                    .timeout(Duration.ofSeconds(5)).build(), BodyHandlers.discarding()).statusCode() == 200;
        } catch (IOException e) {
            return false;                                            // not listening yet
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    /** SIGKILL. */
    public void kill() {
        process.destroyForcibly();
        await().atMost(Duration.ofSeconds(10)).until(() -> !process.isAlive());
    }

    /** SIGTERM, as {@code docker stop} does it. Returns at once. */
    public void stop() {
        process.destroy();
    }

    /** Whether it has ended by itself within this time. */
    public boolean endsWithin(Duration atMost) throws InterruptedException {
        return process.waitFor(atMost.toMillis(), TimeUnit.MILLISECONDS);
    }

    public String log() {
        try {
            return Files.readString(log);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void close() {
        kill();
    }
}
