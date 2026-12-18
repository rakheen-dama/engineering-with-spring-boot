package com.engineeringwithspringboot.showcase.paymentsystem.vault;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

/**
 * The card fields in a real browser against the real vault: a card typed into the iframe reaches the card network, and the
 * shop's page gets a token. Needs {@code npm ci} in {@code qa/}, its browser, and the ports 31100 and 31140 free:
 * {@code BROWSER_TESTS=true ./gradlew -p showcase :payment-system:card-vault:test --tests '*BrowserTest'}.
 */
@EnabledIfEnvironmentVariable(named = "BROWSER_TESTS", matches = "true")
class CardFrameBrowserTest extends VaultTest {

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void aCardTypedIntoTheFrameReachesTheNetworkAndNobodyElse(@TempDir Path folder) throws Exception {
        var gateway = HttpServer.create(new InetSocketAddress("localhost", 31100), 0);
        gateway.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        gateway.createContext("/v1/", this::forward);
        gateway.start();
        try {
            var log = folder.resolve("output");
            var script = new ProcessBuilder("node", Path.of("src/test/browser/card-frame.mjs").toAbsolutePath().toString(),
                    Path.of("../qa").toAbsolutePath().normalize().toString()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
            boolean ended;
            try {
                ended = script.waitFor(60, TimeUnit.SECONDS);
            } finally {
                script.descendants().forEach(ProcessHandle::destroyForcibly);       // the browser
                script.destroyForcibly();
            }
            var output = Files.readString(log).strip();
            assertThat(ended).as("ended within a minute: " + output).isTrue();
            assertThat(script.exitValue()).as(output).isZero();

            var token = output.lines().toList().getLast();
            var reference = reference();
            assertThat(charge(token, reference).text("status")).isEqualTo("approved");
            assertThat(NETWORK.requests(reference)).singleElement()
                    .satisfies(sent -> assertThat(sent.get("pan").asString()).isEqualTo("4242424242424242"));
        } finally {
            gateway.stop(0);
        }
    }

    /** As the gateway does for the card fields: no login, its own caller token, the merchant from the publishable key. */
    private void forward(HttpExchange exchange) throws IOException {
        try (exchange) {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + exchange.getRequestURI()))
                    .method(exchange.getRequestMethod(),
                            HttpRequest.BodyPublishers.ofByteArray(exchange.getRequestBody().readAllBytes()))
                    .header("X-Caller-Token", GATEWAY);
            if ("Bearer pk_test_demo".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                request.header("X-Merchant-Id", MERCHANT).header("Content-Type", "application/json");
            }
            var answer = http.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
            answer.headers().map().forEach((name, values) -> {
                if (!Set.of("content-length", "transfer-encoding", "connection", "date").contains(name.toLowerCase())) {
                    exchange.getResponseHeaders().put(name, values);
                }
            });
            exchange.sendResponseHeaders(answer.statusCode(), answer.body().length);
            exchange.getResponseBody().write(answer.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
