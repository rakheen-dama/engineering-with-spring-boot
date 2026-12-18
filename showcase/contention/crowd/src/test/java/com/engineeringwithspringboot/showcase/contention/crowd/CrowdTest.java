package com.engineeringwithspringboot.showcase.contention.crowd;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;

/** The crowd against a stand-in for the app: everybody arrives, and every answer is counted as what it was. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "management.server.port=0", "management.tracing.export.enabled=false", "LOG_FORMAT="})
class CrowdTest {

    private static final AtomicInteger HOLDS = new AtomicInteger();
    private static final Set<String> BUYERS = ConcurrentHashMap.newKeySet();
    private static final HttpServer APP = app();

    @LocalServerPort
    int port;

    /** First hold: yes. Then taken, sold out, limit reached, and a 503 for everybody else. Payments go through. */
    private static HttpServer app() {
        try {
            var order = "{\"order\":{\"id\":\"01a286e1-5406-7b5d-b9a2-35f9c181dcbc\",\"seats\":[\"A5\"],\"standing\":0,\"tickets\":[%s]}}";
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 100);
            server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            server.createContext("/", exchange -> {
                var asked = new String(exchange.getRequestBody().readAllBytes(), UTF_8);
                int status = 200;
                String body;
                if (exchange.getRequestURI().getPath().endsWith("/pay")) {
                    body = order.formatted("{\"id\":\"01a286e1-5406-7b5d-b9a2-35f9c181dcbd\",\"seat\":\"A5\"}");
                } else {
                    BUYERS.add(asked.replaceAll(".*\"buyer\":\"([^\"]+)\".*", "$1"));
                    int n = HOLDS.incrementAndGet();
                    status = n == 1 ? 201 : n == 4 ? 422 : n > 4 ? 503 : 409;
                    body = n == 1 ? order.formatted("") : n > 4 ? "{\"detail\":\"the database is unavailable\"}"
                            : "{\"code\":\"" + (n == 2 ? "seat-taken" : n == 3 ? "sold-out" : "limit-reached") + "\",\"detail\":\"no\"}";
                }
                exchange.getResponseHeaders().add("Content-Type", status < 300 ? "application/json" : "application/problem+json");
                exchange.sendResponseHeaders(status, body.length());
                exchange.getResponseBody().write(body.getBytes(UTF_8));
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("APP_URL", () -> "http://127.0.0.1:" + APP.getAddress().getPort());
    }

    @AfterAll
    static void stop() {
        APP.stop(0);
    }

    @Test
    void countsWhatEveryBuyerWasTold() {
        var http = RestClient.create("http://127.0.0.1:" + port);
        var started = http.post().uri("/runs").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("eventId", 1, "scenario", "same-seat", "buyers", 20, "seat", "A5", "pay", true))
                .retrieve().body(Run.View.class);

        Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> view(http, started).done());

        var run = view(http, started);
        assertThat(run.told()).isEqualTo(Map.of("held", 1, "taken", 1, "sold-out", 1, "limit-reached", 1, "error", 16));
        assertThat(run.paid()).isEqualTo(1);
        assertThat(run.tickets()).isEqualTo(1);
        assertThat(run.results()).hasSize(20);
        assertThat(BUYERS).as("every buyer has a name of their own").hasSize(20);
    }

    @Test
    void refusesARunItCantPlay() {
        var http = RestClient.builder().baseUrl("http://127.0.0.1:" + port)
                .defaultStatusHandler(status -> true, (request, response) -> { }).build();
        var answer = http.post().uri("/runs").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("eventId", 1, "scenario", "stampede", "buyers", 1001)).retrieve().toEntity(String.class);
        assertThat(answer.getStatusCode().value()).isEqualTo(400);
        assertThat(answer.getBody()).contains("\"scenario\"", "\"buyers\"");
    }

    private static Run.View view(RestClient http, Run.View run) {
        return http.get().uri("/runs/{id}", run.id()).retrieve().body(Run.View.class);
    }
}
