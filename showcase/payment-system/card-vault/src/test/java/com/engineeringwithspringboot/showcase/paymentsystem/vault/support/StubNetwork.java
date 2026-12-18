package com.engineeringwithspringboot.showcase.paymentsystem.vault.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A card network that does as it is told, and remembers what it was sent. */
public final class StubNetwork {

    public interface Reply {
        void to(HttpExchange exchange, JsonNode request) throws IOException, InterruptedException;
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    public static final Reply APPROVE = (exchange, request) -> answer(exchange, 200, approval(request));
    public static final Reply DECLINE = (exchange, request) -> answer(exchange, 200,
            authorization(request, "declined", null, "card_declined"));
    /** Reads the request and never answers it. */
    public static final Reply SILENCE = (exchange, request) -> Thread.sleep(60_000);
    /** Closes the connection instead of answering. */
    public static final Reply BREAK = (exchange, request) -> exchange.close();

    private final HttpServer server;
    private final List<JsonNode> requests = new CopyOnWriteArrayList<>();
    private final List<String> tokens = new CopyOnWriteArrayList<>();
    private volatile Reply reply = APPROVE;

    public StubNetwork() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 256);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/authorizations", exchange -> {
            var request = JSON.readTree(exchange.getRequestBody().readAllBytes());
            requests.add(request);
            tokens.add(exchange.getRequestHeaders().getFirst("X-Caller-Token"));
            try {
                reply.to(exchange, request);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public void replies(Reply reply) {
        this.reply = reply;
    }

    public List<JsonNode> requests(String reference) {
        return requests.stream().filter(r -> r.path("reference").asString().equals(reference)).toList();
    }

    public List<String> callerTokens() {
        return tokens;
    }

    public static String approval(JsonNode request) {
        return authorization(request, "approved", "123456", null);
    }

    public static String authorization(JsonNode request, String status, String authCode, String declineCode) {
        var answer = JSON.createObjectNode();
        answer.put("reference", request.path("reference").asString()).put("order", request.path("order").asString())
                .put("merchant", request.path("merchant").asString()).put("last4", "4242")
                .put("amount", request.path("amount").asLong()).put("currency", request.path("currency").asString())
                .put("status", status).put("authCode", authCode).put("declineCode", declineCode)
                .put("at", "2026-12-18T10:00:00Z").put("aFieldAddedLater", true);
        return answer.toString();
    }

    public static void answer(HttpExchange exchange, int status, String body) throws IOException {
        var bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
