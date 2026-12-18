package com.engineeringwithspringboot.showcase.paymentsystem.shop.support;

import com.engineeringwithspringboot.showcase.paymentsystem.shop.copperbell.Signing;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import tools.jackson.databind.json.JsonMapper;

/** Copperbell's API as the contracts describe it, as far as the shop uses it. Refuses a wrong signature. */
public final class StubCopperbell {

    public static final String SECRET_KEY = "0123456789abcdef0123456789abcdef";
    public static final String WEBHOOK_SECRET = "whsec_0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    public record Seen(String method, String path, String idempotencyKey, String body) {
    }

    /** What one charge is answered with: a status and a body, or (status 0) nothing: the connection is closed. */
    public record Reply(int status, Map<String, Object> body) {
    }

    public static final class Intent {
        public volatile String status = "requires_payment_method";
        public volatile String lastError;
    }

    public final List<Seen> seen = new CopyOnWriteArrayList<>();
    public final Map<String, Intent> intents = new ConcurrentHashMap<>();
    public final Map<String, String> endpoints = new ConcurrentHashMap<>();        // id -> url
    public final ConcurrentLinkedQueue<Reply> charges = new ConcurrentLinkedQueue<>();
    private final HttpServer server;

    public StubCopperbell(int port) {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::handle);
        server.start();
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public static Reply attempt(String status, String declineCode) {
        var body = new LinkedHashMap<String, Object>();
        body.put("id", "tx_1");
        body.put("status", status);
        body.put("declineCode", declineCode);
        return new Reply(201, body);
    }

    public static Reply problem(int status, String code, String... more) {
        var body = new LinkedHashMap<String, Object>(Map.of("status", status, "code", code));
        for (int i = 0; i < more.length; i += 2) {
            body.put(more[i], more[i + 1]);
        }
        return new Reply(status, body);
    }

    public static final Reply NO_ANSWER = new Reply(0, Map.of());

    private void handle(HttpExchange exchange) throws IOException {
        if (exchange.getRequestURI().getPath().startsWith("/v1/elements/")) {
            page(exchange);
            return;
        }
        if (exchange.getRequestURI().getPath().startsWith("/stub/")) {
            told(exchange);
            return;
        }
        var body = exchange.getRequestBody().readAllBytes();
        var headers = exchange.getRequestHeaders();
        var method = exchange.getRequestMethod();
        var path = exchange.getRequestURI().toString();
        var key = headers.getFirst("Idempotency-Key");
        var expected = Signing.request(SECRET_KEY, headers.getFirst("X-Timestamp"), headers.getFirst("X-Nonce"), method,
                path, key, body);
        if (!expected.equals(headers.getFirst("X-Signature"))) {
            answer(exchange, problem(401, "signature-mismatch"));
            return;
        }
        seen.add(new Seen(method, path, key, new String(body)));
        answer(exchange, reply(method, path, body));
    }

    /** Card fields that hand out a new token each time, as contracts/card-fields.md has it, without any fields. */
    private static void page(HttpExchange exchange) throws IOException {
        var html = """
                <!doctype html><p>Card fields (stub)</p><script>
                  const shop = new URLSearchParams(location.search).get("parent");
                  let tokens = 0;
                  addEventListener("message", ({ origin, data }) => {
                    if (origin !== shop || data.type !== "copperbell:tokenize") return;
                    parent.postMessage(window.refuse
                      ? { type: "copperbell:error", requestId: data.requestId, code: "incomplete", message: "Check the card number." }
                      : { type: "copperbell:token", requestId: data.requestId, token: "tok_" + ++tokens, card: {} }, shop);
                  });
                  parent.postMessage({ type: "copperbell:ready" }, shop);
                </script>""".getBytes();
        exchange.getResponseHeaders().set("Content-Type", "text/html");
        exchange.sendResponseHeaders(200, html.length);
        try (var out = exchange.getResponseBody()) {
            out.write(html);
        }
    }

    /** The browser test says what comes next. */
    private void told(HttpExchange exchange) throws IOException {
        var parameters = new LinkedHashMap<String, String>();
        for (var pair : exchange.getRequestURI().getQuery().split("&")) {
            var value = pair.substring(pair.indexOf('=') + 1);
            parameters.put(pair.substring(0, pair.indexOf('=')), value.isEmpty() ? null : value);
        }
        if (exchange.getRequestURI().getPath().equals("/stub/charge")) {
            charges.add(attempt(parameters.get("status"), parameters.get("declineCode")));
        } else {
            var intent = intents.get(parameters.get("id"));
            intent.lastError = parameters.get("lastError");
            intent.status = parameters.get("status");
        }
        answer(exchange, new Reply(200, Map.of()));
    }

    private Reply reply(String method, String path, byte[] body) {
        if (path.equals("/v1/payment-intents")) {
            var id = "pi_" + String.format("%024d", System.nanoTime());
            intents.put(id, new Intent());
            return new Reply(201, Map.of("id", id, "status", "requires_payment_method"));
        }
        if (path.endsWith("/transactions")) {
            return charges.remove();
        }
        if (path.startsWith("/v1/payment-intents/")) {
            var intent = intents.get(path.substring("/v1/payment-intents/".length()));
            var answer = new LinkedHashMap<String, Object>();
            answer.put("status", intent.status);
            answer.put("lastError", intent.lastError);
            return new Reply(200, answer);
        }
        if (method.equals("GET")) {
            var items = new ArrayList<Map<String, String>>();
            endpoints.forEach((id, url) -> items.add(Map.of("id", id, "url", url)));
            return new Reply(200, Map.of("items", items));
        }
        if (method.equals("DELETE")) {
            endpoints.remove(path.substring("/v1/webhook-endpoints/".length()));
            return new Reply(204, Map.of());
        }
        var url = JSON.readTree(body).get("url").asString();
        for (var endpoint : endpoints.entrySet()) {
            if (endpoint.getValue().equals(url)) {
                return problem(409, "webhook-endpoint-exists", "endpointId", endpoint.getKey());
            }
        }
        var id = "we_" + String.format("%024x", System.nanoTime());
        endpoints.put(id, url);
        return new Reply(201, Map.of("id", id, "url", url, "secret", WEBHOOK_SECRET));
    }

    private static void answer(HttpExchange exchange, Reply reply) throws IOException {
        if (reply.status() == 0) {
            exchange.close();
            return;
        }
        if (reply.status() == 204) {
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
            return;
        }
        var bytes = JSON.writeValueAsBytes(reply.body());
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(reply.status(), bytes.length);
        try (var out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
