package com.engineeringwithspringboot.showcase.paymentsystem.payments.stream;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** Kafka Connect's REST API as far as we use it, down until started. */
final class ConnectStub implements AutoCloseable {

    final List<String> changes = new CopyOnWriteArrayList<>();     // every PUT and POST it got
    final AtomicInteger positionsAsked = new AtomicInteger();
    volatile String taskState = "RUNNING";
    volatile boolean positionSaved = true;
    private volatile String config;
    private final int port;
    private HttpServer server;

    ConnectStub() throws IOException {
        try (var free = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            port = free.getLocalPort();
        }
    }

    String url() {
        return "http://127.0.0.1:" + port;
    }

    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/connectors/payments", this::answer);
        server.start();
    }

    private void answer(HttpExchange exchange) throws IOException {
        try (exchange) {
            var what = exchange.getRequestURI().toString().substring("/connectors/payments".length());
            var body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (!exchange.getRequestMethod().equals("GET")) {
                changes.add(exchange.getRequestMethod() + " " + what);
            }
            if (exchange.getRequestMethod().equals("PUT")) {
                config = body;
            } else if (what.startsWith("/restart")) {
                taskState = "RUNNING";
            }
            if (what.equals("/offsets")) {
                positionsAsked.incrementAndGet();
            }
            if (config == null) {
                reply(exchange, 404, "{\"error_code\":404,\"message\":\"Connector payments not found\"}");
                return;
            }
            reply(exchange, 200, switch (what) {
                case "/config" -> "{\"name\":\"payments\"," + config.substring(1);
                case "/status" -> "{\"name\":\"payments\",\"connector\":{\"state\":\"RUNNING\",\"worker_id\":\"w\"},"
                        + "\"tasks\":[{\"id\":0,\"state\":\"" + taskState + "\",\"worker_id\":\"w\"}],\"type\":\"source\"}";
                case "/offsets" -> "{\"offsets\":" + (positionSaved ? "[{\"partition\":{},\"offset\":{\"lsn\":1}}]" : "[]") + "}";
                default -> "{}";
            });
        }
    }

    private static void reply(HttpExchange exchange, int status, String json) throws IOException {
        var bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    @Override
    public void close() {
        stop();
    }

    void stop() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }
}
