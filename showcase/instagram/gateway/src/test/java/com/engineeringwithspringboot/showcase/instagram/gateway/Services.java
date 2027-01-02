package com.engineeringwithspringboot.showcase.instagram.gateway;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import org.springframework.http.HttpHeaders;

/**
 * Stand-ins for the services behind the gateway: each records what reaches it and answers 200 with its name, unless a
 * test says otherwise.
 */
final class Services {

    static final String POST = "post-service";
    static final String FOLLOW = "follow-service";
    static final String FEED = "feed-service";
    static final String PROCESSING = "processing-service";
    static final String WORKER = "feed-worker";
    static final List<String> NAMES = List.of(POST, FOLLOW, FEED, PROCESSING, WORKER);
    /** Those a route leads to. */
    static final List<String> ROUTED = List.of(POST, FOLLOW, FEED, PROCESSING);

    record Received(String service, String method, String target, HttpHeaders headers, byte[] body) {
    }

    interface Answer {
        void to(HttpExchange exchange) throws IOException;
    }

    final List<Received> received = new CopyOnWriteArrayList<>();
    private final Map<String, Answer> answers = new ConcurrentHashMap<>();
    private final Map<String, HttpServer> servers = new ConcurrentHashMap<>();

    Services() {
        NAMES.forEach(name -> start(name, 0));
    }

    private void start(String name, int port) {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 256);
            server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            server.createContext("/", exchange -> handle(name, exchange));
            server.start();
            servers.put(name, server);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Deployed anew: its connections are closed, and the next instance listens at the same address. */
    void restart(String name) {
        int port = servers.get(name).getAddress().getPort();
        servers.get(name).stop(0);
        start(name, port);
    }

    void reset() {
        received.clear();
        answers.clear();
    }

    String url(String service) {
        return "http://127.0.0.1:" + servers.get(service).getAddress().getPort();
    }

    /** Instead of the 200, from now on. */
    void answer(String service, Answer answer) {
        answers.put(service, answer);
    }

    Received onlyOne() {
        if (received.size() != 1) {
            throw new AssertionError("expected one forwarded request, got " + received.stream()
                    .map(r -> r.method() + " " + r.target()).toList());
        }
        return received.getFirst();
    }

    private void handle(String service, HttpExchange exchange) throws IOException {
        var headers = new HttpHeaders();
        exchange.getRequestHeaders().forEach(headers::addAll);
        received.add(new Received(service, exchange.getRequestMethod(), exchange.getRequestURI().toString(), headers,
                exchange.getRequestBody().readAllBytes()));
        answers.getOrDefault(service, ok -> json(ok, 200, "{\"from\":\"" + service + "\"}")).to(exchange);
    }

    static void json(HttpExchange exchange, int status, String body) throws IOException {
        answer(exchange, status, "application/json", body);
    }

    static void answer(HttpExchange exchange, int status, String contentType, String body) throws IOException {
        var bytes = body.getBytes(UTF_8);
        exchange.getResponseHeaders().add("Content-Type", contentType);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
