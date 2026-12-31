package com.engineeringwithspringboot.showcase.uber.ride.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

/** The city's maps and location-service, as contracts/openapi/internal-api.yaml has them. */
public final class Neighbours {

    /** Answers one request. */
    public interface Behaviour {
        Reply to(int nth) throws InterruptedException;
    }

    public record Reply(int status, String body) {
    }

    public static final Reply ROUTE = new Reply(200, "{\"metres\": 6500, \"seconds\": 783, \"newField\": 1}");
    public static final Reply REFUSED = new Reply(503, "{\"status\": 503, \"code\": \"maps-refused\"}");

    private static final HttpServer SERVER = start();
    private static volatile Behaviour maps = nth -> ROUTE;
    private static volatile Behaviour positions = nth -> new Reply(200, "{\"position\": null}");
    /** Path, query and token of what the maps and location-service were asked. */
    private static final List<String> ASKED = new CopyOnWriteArrayList<>();

    private Neighbours() {
    }

    public static String url() {
        return "http://127.0.0.1:" + SERVER.getAddress().getPort();
    }

    public static void maps(Behaviour behaviour) {
        ASKED.clear();
        maps = behaviour;
    }

    public static void positions(Behaviour behaviour) {
        ASKED.clear();
        positions = behaviour;
    }

    static void asUsual() {
        maps(nth -> ROUTE);
        positions(nth -> new Reply(200, "{\"position\": null}"));
    }

    public static List<String> asked() {
        return List.copyOf(ASKED);
    }

    private static HttpServer start() {
        try {
            var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            server.createContext("/maps/route", exchange -> answer(exchange, maps));
            server.createContext("/internal/drivers/", exchange -> answer(exchange, positions));
            server.createContext("/v1/traces", exchange -> {                 // Jaeger, for tests that trace and don't look
                try (exchange) {
                    exchange.getRequestBody().readAllBytes();
                    exchange.sendResponseHeaders(200, -1);
                }
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void answer(HttpExchange exchange, Behaviour behaviour) throws IOException {
        ASKED.add(exchange.getRequestURI() + " " + exchange.getRequestHeaders().getFirst("X-Caller-Token"));
        try (exchange) {
            var reply = behaviour.to(ASKED.size());
            var body = reply.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(reply.status(), body.length);
            exchange.getResponseBody().write(body);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
