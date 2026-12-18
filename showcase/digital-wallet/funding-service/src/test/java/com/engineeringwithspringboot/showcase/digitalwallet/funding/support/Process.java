package com.engineeringwithspringboot.showcase.digitalwallet.funding.support;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.FundingApplication;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.awaitility.Awaitility;

/** funding-service as a process of its own, to be killed. It asks sooner than in production: first after 1 s. */
public final class Process {

    private final java.lang.Process process;
    private final Api api;

    private Process(java.lang.Process process, int port) {
        this.process = process;
        this.api = new Api(port);
    }

    public static Process start(String database, String wallet, String network) {
        int port = freePort();
        var command = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Xmx160m", "-XX:TieredStopAtLevel=1", FundingApplication.class.getName(),
                "--server.address=127.0.0.1", "--management.server.port=0", "--management.tracing.export.enabled=false",
                "--funding.settle.poll-interval=50ms", "--funding.settle.first-check=1s", "--funding.settle.check-base=200ms",
                "--funding.settle.check-max=1s");
        command.environment().putAll(Map.of("CLASSPATH", System.getProperty("java.class.path"), "PORT", "" + port,
                "LOG_FORMAT", "", "FUNDING_DB_URL", database, "FUNDING_DB_PASSWORD", Postgres.PASSWORD,
                "WALLET_URL", wallet, "PAYMENT_NETWORK_URL", network, "FUNDING_BOOKS_INTERVAL", "1d"));
        command.environment().putAll(Map.of("GATEWAY_TO_FUNDING_TOKEN", Api.GATEWAY, "NETWORK_WEBHOOK_SECRET", Api.SECRET,
                "FUNDING_TO_WALLET_TOKEN", "test-token-funding-to-wallet",
                "FUNDING_TO_NETWORK_TOKEN", "test-token-funding-to-network"));
        command.redirectErrorStream(true).redirectOutput(
                ProcessBuilder.Redirect.appendTo(new File("build/killed-service.log")));
        try {
            var started = new Process(command.start(), port);
            Runtime.getRuntime().addShutdownHook(new Thread(started::kill));
            Awaitility.await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(100)).until(started::answers);
            return started;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private boolean answers() {
        if (!process.isAlive()) {
            throw new IllegalStateException("the service ended by itself; see build/killed-service.log");
        }
        try {
            return api.get("operator", "/v3/api-docs").status() == 200;
        } catch (UncheckedIOException e) {
            return false;
        }
    }

    public Api api() {
        return api;
    }

    /** SIGKILL: nothing is finished, closed or written down. */
    public void kill() {
        process.destroyForcibly();
        try {
            process.waitFor();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static int freePort() {
        try (var socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
