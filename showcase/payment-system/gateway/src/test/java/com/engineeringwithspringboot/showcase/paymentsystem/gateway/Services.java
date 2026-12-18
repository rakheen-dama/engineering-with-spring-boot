package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import org.springframework.http.HttpHeaders;

/**
 * Stand-ins for the services behind the gateway, made from the contracts: each records what reaches it and answers 200
 * with its name, unless a test says otherwise. payment-service also knows the merchants' signing keys.
 */
final class Services implements AutoCloseable {

    static final List<String> NAMES = List.of("payment-service", "card-vault", "reconciliation-service",
            "webhook-service", "card-network", "demo-shop");
    static final Merchant DEMO = new Merchant("m_demo", "pk_test_demo00000000000000000000",
            "0123456789abcdef0123456789abcdef");
    static final Merchant OTHER = new Merchant("m_other", "pk_test_other0000000000000000000",
            "fedcba9876543210fedcba9876543210");

    record Merchant(String id, String publishableKey, String secretKey) {
    }

    record Received(String service, String method, String target, HttpHeaders headers, String body) {
    }

    interface Answer {
        void to(HttpExchange exchange) throws IOException;
    }

    final List<Received> received = new CopyOnWriteArrayList<>();
    final List<String> keyLookups = new CopyOnWriteArrayList<>();
    final Map<String, Merchant> merchants = new ConcurrentHashMap<>();
    private final Map<String, Answer> answers = new ConcurrentHashMap<>();
    private final Map<String, HttpServer> servers = new LinkedHashMap<>();

    Services() {
        reset();
        NAMES.forEach(name -> {
            try {
                var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
                server.createContext("/", exchange -> handle(name, exchange));
                server.start();
                servers.put(name, server);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    void reset() {
        received.clear();
        keyLookups.clear();
        answers.clear();
        merchants.clear();
        merchants.put(DEMO.publishableKey(), DEMO);
        merchants.put(OTHER.publishableKey(), OTHER);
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
        var body = new String(exchange.getRequestBody().readAllBytes(), UTF_8);
        var target = exchange.getRequestURI().toString();
        if (service.equals("payment-service") && target.startsWith("/internal/signing-keys/")) {
            signingKey(exchange, target.substring(target.lastIndexOf('/') + 1), headers);
            return;
        }
        received.add(new Received(service, exchange.getRequestMethod(), target, headers, body));
        answers.getOrDefault(service, ok -> json(ok, 200, "{\"from\":\"" + service + "\"}")).to(exchange);
    }

    private void signingKey(HttpExchange exchange, String publishableKey, HttpHeaders headers) throws IOException {
        keyLookups.add(publishableKey);
        var merchant = merchants.get(publishableKey);
        if (!"token-payments".equals(headers.getFirst("X-Caller-Token"))) {
            json(exchange, 401, "{\"code\":\"caller-unknown\"}");
        } else if (merchant == null) {
            json(exchange, 404, "{\"code\":\"not-found\"}");
        } else {
            json(exchange, 200, "{\"merchantId\":\"" + merchant.id() + "\",\"secretKey\":\"" + merchant.secretKey()
                    + "\",\"addedLater\":true}");
        }
    }

    static void json(HttpExchange exchange, int status, String body) throws IOException {
        var bytes = body.getBytes(UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    @Override
    public void close() {
        servers.values().forEach(server -> server.stop(0));
    }
}
