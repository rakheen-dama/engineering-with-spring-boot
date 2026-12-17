package com.engineeringwithspringboot.showcase.webhooks.gateway;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Security review of #63 (S2): the gateway matched a route on the raw path, which keeps {@code ..}, {@code .} and
 * {@code ;} segments, and forwarded that raw path; the service behind it then normalized it somewhere else, e.g.
 * {@code /api/accounts/a/orders/..;/..;/..;/actuator/env} matched the orders route and reached orders-service's
 * {@code /actuator/env}. A path with dot segments, path parameters or encoded dots is refused at the edge with a 400
 * ProblemDetail, and nothing is forwarded. Requests are written to a raw socket, so no client normalizes them first.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=gateway", "management.server.port=0", "management.tracing.export.enabled=false",
        "LOG_FORMAT=", "DEMO_MERCHANT_URL="})
class PathConfinementTest {

    private static final List<String> RECEIVED = new CopyOnWriteArrayList<>();
    private static final HttpServer BACKEND = backend();

    @LocalServerPort
    int port;

    private static HttpServer backend() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                RECEIVED.add(exchange.getRequestURI().getRawPath());
                var body = "{}".getBytes(UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry registry) {
        var url = "http://127.0.0.1:" + BACKEND.getAddress().getPort();
        registry.add("ORDERS_URL", () -> url);
        registry.add("SUBSCRIPTIONS_URL", () -> url);
        registry.add("DELIVERY_URL", () -> url);
    }

    @AfterAll
    static void stop() {
        BACKEND.stop(0);
    }

    @BeforeEach
    void clear() {
        RECEIVED.clear();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/accounts/acct_a/orders/..;/..;/..;/actuator/env",
            "/api/accounts/acct_a/orders/../../acct_b/orders",
            "/api/accounts/acct_a/orders/%2e%2e/%2e%2e/acct_b/orders",
            "/api/accounts/acct_a/orders/%2E%2E;/%2E%2E;/acct_b/endpoints",
            "/api/accounts/acct_a/orders/./x",
            "/api/accounts/acct_a/orders;jsessionid=1",
            "/api/accounts/acct_a;x=1/endpoints",
            "/api/accounts/acct_a/deliveries/%2e/1"})
    void aPathThatIsNotPlainIsRefusedAndNothingIsForwarded(String path) throws IOException {
        var response = get(path);

        assertThat(RECEIVED).as("paths forwarded for %s", path).isEmpty();
        assertThat(response).startsWith("HTTP/1.1 400");
        assertThat(response).containsIgnoringCase("content-type: application/problem+json");
    }

    @Test
    void aPlainPathIsStillForwardedAsSent() throws IOException {
        var response = get("/api/accounts/acct_a/orders/7d1c0e8e-1111-4c3f-9d2a-0c8f6a7b9e10");

        assertThat(response).startsWith("HTTP/1.1 200");
        assertThat(RECEIVED).containsExactly("/accounts/acct_a/orders/7d1c0e8e-1111-4c3f-9d2a-0c8f6a7b9e10");
    }

    private String get(String rawPath) throws IOException {
        try (var socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(10_000);
            OutputStream out = socket.getOutputStream();
            out.write(("GET " + rawPath + " HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n").getBytes(UTF_8));
            out.flush();
            InputStream in = socket.getInputStream();
            return new String(in.readAllBytes(), UTF_8);
        }
    }
}
