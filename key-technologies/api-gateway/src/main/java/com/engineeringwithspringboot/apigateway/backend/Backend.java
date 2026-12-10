package com.engineeringwithspringboot.apigateway.backend;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.function.Function;

/**
 * A stand-in microservice: a plain JDK HTTP server on its own port that the gateway reaches over real
 * TCP. It records every request it receives ({@link #received()}), which is how the contracts see what
 * got past the gateway. {@code GET /health} answers 200 and is not recorded.
 */
public final class Backend {

    private final String name;
    private final Function<Received, Reply> behaviour;
    private final List<Received> received = new CopyOnWriteArrayList<>();
    private volatile HttpServer server;
    private volatile int port;

    Backend(String name, int port, Function<Received, Reply> behaviour) {
        this.name = name;
        this.port = port;
        this.behaviour = behaviour;
    }

    public String name() {
        return name;
    }

    public URI uri() {
        return URI.create("http://127.0.0.1:" + port);
    }

    public List<Received> received() {
        return List.copyOf(received);
    }

    public void reset() {
        received.clear();
    }

    public boolean running() {
        return server != null;
    }

    /** Binds the port (a random one the first time if it is 0, then the same one again). */
    public synchronized void start() {
        if (server != null) return;
        try {
            var http = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
            http.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            http.createContext("/", this::handle);
            http.start();
            port = http.getAddress().getPort();
            server = http;
        } catch (IOException e) {
            throw new UncheckedIOException("starting backend " + name + " on port " + port, e);
        }
    }

    /** Closes the port: new connections are refused, as if the process had died. */
    public synchronized void stop() {
        if (server == null) return;
        server.stop(0);
        server = null;
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (exchange.getRequestURI().getPath().equals("/health")) {
                write(exchange, Reply.json(200, "{\"status\":\"UP\"}"));
                return;
            }
            var headers = new LinkedHashMap<String, List<String>>();
            exchange.getRequestHeaders().forEach((k, v) -> headers.put(k.toLowerCase(), List.copyOf(v)));
            var request = new Received(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                    exchange.getRequestURI().getRawQuery(), Map.copyOf(headers),
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            received.add(request);
            write(exchange, behaviour.apply(request));
        }
    }

    private static void write(HttpExchange exchange, Reply reply) throws IOException {
        reply.headers().forEach((k, v) -> exchange.getResponseHeaders().set(k, v));
        var body = reply.body().getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(reply.status(), body.length == 0 ? -1 : body.length);
        if (body.length > 0) exchange.getResponseBody().write(body);
    }

    @Override
    public String toString() {
        return name + "@" + uri();
    }
}
