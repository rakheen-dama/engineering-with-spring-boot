package com.engineeringwithspringboot.showcase.instagram.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Two copies of a service behind one name (compose's DNS gives every copy's address) share the work. Here the name is
 * {@code localhost}, which has two addresses, 127.0.0.1 and ::1: a copy listens on each, on the same port.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=gateway", "management.server.port=0", "server.address=127.0.0.1", "management.server.address=127.0.0.1",
        "management.tracing.export.enabled=false",
        "LOG_FORMAT=", "GATEWAY_TO_POST_TOKEN=token-of-post-service", "GATEWAY_TO_FOLLOW_TOKEN=token-of-follow-service",
        "GATEWAY_TO_FEED_TOKEN=token-of-feed-service", "GATEWAY_TO_PROCESSING_TOKEN=token-of-processing-service"})
class CopiesTest {

    private static final int PORT = freePort();
    private static final AtomicInteger FIRST = new AtomicInteger();
    private static final AtomicInteger SECOND = new AtomicInteger();
    private static final List<HttpServer> COPIES = new ArrayList<>();

    @LocalServerPort
    int port;

    @DynamicPropertySource
    static void addresses(DynamicPropertyRegistry registry) {
        for (var service : new String[] {"POST", "FOLLOW", "PROCESSING"}) {
            registry.add(service + "_URL", () -> "http://127.0.0.1:1");
            registry.add(service + "_HEALTH_URL", () -> "http://127.0.0.1:1");
        }
        registry.add("FEED_URL", () -> "http://localhost:" + PORT);
        registry.add("FEED_HEALTH_URL", () -> "http://localhost:" + PORT);
    }

    @BeforeAll
    static void start() throws IOException {
        assumeTrue(InetAddress.getAllByName("localhost").length >= 2 && NetworkInterface.getByInetAddress(InetAddress.getByName("::1")) != null,
                "localhost has one address here");
        COPIES.add(copy("127.0.0.1", FIRST));
        COPIES.add(copy("::1", SECOND));
    }

    @AfterAll
    static void stop() {
        COPIES.forEach(copy -> copy.stop(0));
    }

    @Test
    void twoCopiesShareTheWork() throws Exception {
        var http = HttpClient.newHttpClient();
        try (var phones = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int round = 0; round < 5; round++) {
                var answers = new ArrayList<Future<Integer>>();
                for (int i = 0; i < 40; i++) {
                    answers.add(phones.submit(() -> http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port
                            + "/api/docs/feed-service")).timeout(Duration.ofSeconds(10)).build(),
                            BodyHandlers.ofString()).statusCode()));
                }
                for (var answer : answers) {
                    assertThat(answer.get()).isEqualTo(200);
                }
            }
        }
        assertThat(FIRST.get() + SECOND.get()).isEqualTo(200);
        assertThat(Math.min(FIRST.get(), SECOND.get())).as("each copy's share of 200: %d and %d", FIRST.get(), SECOND.get())
                .isGreaterThanOrEqualTo(40);
    }

    private static HttpServer copy(String address, AtomicInteger answered) {
        try {
            var server = HttpServer.create(new InetSocketAddress(InetAddress.getByName(address), PORT), 100);
            server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            server.createContext("/", exchange -> {
                answered.incrementAndGet();
                try {
                    Thread.sleep(50);                                       // so that the requests overlap
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                var body = "{}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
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
