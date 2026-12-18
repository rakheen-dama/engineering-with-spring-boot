package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Stubs of the card network and of payment-service, as contracts/openapi/internal-api.yaml describes them. */
public final class Outside {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** One request as it arrived, in the order in which both stubs got them. */
    public record Call(String service, String what, String reference, JsonNode body, String traceparent, String token) {
    }

    public record Line(String reference, String order, String merchant, long amount, String currency) {
    }

    public final List<Call> calls = new CopyOnWriteArrayList<>();

    // ── the card network ──
    /** reference -> approved, declined or reversed; absent: never received. */
    public final Map<String, String> authorizations = new ConcurrentHashMap<>();
    public final Map<LocalDate, List<Line>> files = new ConcurrentHashMap<>();
    /** References about which the network answers 500. */
    public final List<String> silent = new CopyOnWriteArrayList<>();
    /** References about which the network answers after the caller's deadline. */
    public final List<String> slow = new CopyOnWriteArrayList<>();
    public final List<LocalDate> missingFiles = new CopyOnWriteArrayList<>();
    /** A file that is asked for waits here. */
    public final Map<LocalDate, CountDownLatch> held = new ConcurrentHashMap<>();

    // ── payment-service ──
    public record Charge(String id, String paymentIntent, String merchantId, long amount, String currency, String status,
                         String resolvedBy) {
    }

    public final Map<String, Charge> charges = new ConcurrentHashMap<>();

    /** reference -> the status somebody else settles it with, just before our resolution arrives. */
    public final Map<String, String> beforeResolution = new ConcurrentHashMap<>();

    private final HttpServer network = server(this::network);
    private final HttpServer payments = server(this::payments);

    public String networkUrl() {
        return "http://127.0.0.1:" + network.getAddress().getPort();
    }

    public String paymentsUrl() {
        return "http://127.0.0.1:" + payments.getAddress().getPort();
    }

    /** What was asked about a reference, in order: "network inquiry", "payments resolution", ... */
    public List<String> asked(String reference) {
        return calls.stream().filter(c -> reference.equals(c.reference())).map(c -> c.service() + " " + c.what()).toList();
    }

    public JsonNode resolution(String reference) {
        return calls.stream().filter(c -> reference.equals(c.reference()) && c.what().equals("resolution"))
                .reduce((first, last) -> last).orElseThrow().body();
    }

    private interface Handler {
        void handle(HttpExchange exchange) throws Exception;
    }

    private static HttpServer server(Handler handler) {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            server.createContext("/", exchange -> {
                try (exchange) {
                    handler.handle(exchange);
                } catch (Exception e) {
                    throw new IOException(e);
                }
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private void network(HttpExchange exchange) throws Exception {
        var path = exchange.getRequestURI().getPath().split("/");
        switch (path[1]) {
            case "inquiries" -> {
                record(exchange, "network", "inquiry", path[2], null);
                var status = authorizations.get(path[2]);
                if (slow.remove(path[2])) {
                    Thread.sleep(3000);
                }
                if (silent.contains(path[2])) {
                    answer(exchange, 500, Map.of("code", "unexpected"));
                } else if (status == null) {
                    answer(exchange, 404, Map.of("code", "not-found", "status", 404));
                } else {
                    answer(exchange, 200, authorization(path[2], status));
                }
            }
            case "reversals" -> {
                var body = JSON.readTree(exchange.getRequestBody().readAllBytes());
                var reference = body.required("reference").asString();
                record(exchange, "network", "reversal", reference, body);
                var known = authorizations.put(reference, "reversed") != null;
                answer(exchange, known ? 200 : 404, known ? authorization(reference, "reversed") : Map.of("code", "not-found"));
            }
            case "settlement-files" -> {
                var date = LocalDate.parse(path[2]);
                record(exchange, "network", "file", path[2], null);
                var held = this.held.get(date);
                if (held != null) {
                    held.await(10, TimeUnit.SECONDS);
                }
                if (missingFiles.contains(date)) {
                    answer(exchange, 503, Map.of("code", "busy"));
                    return;
                }
                var lines = new ArrayList<Map<String, Object>>();
                for (var line : files.getOrDefault(date, List.of())) {
                    lines.add(Map.of("reference", line.reference(), "order", line.order(), "merchant", line.merchant(),
                            "amount", line.amount(), "currency", line.currency(), "authCode", "014467",
                            "at", date + "T12:00:01Z", "newField", "ignored"));
                }
                answer(exchange, 200, Map.of("date", date.toString(),
                        "cutoff", date.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toString(), "lines", lines));
            }
            default -> answer(exchange, 404, Map.of());
        }
    }

    private static Map<String, Object> authorization(String reference, String status) {
        return Map.of("reference", reference, "order", "pi_x", "merchant", "m_demo", "last4", "4242", "amount", 2499,
                "currency", "usd", "status", status, "at", Instant.now().toString(),
                status.equals("declined") ? "declineCode" : "authCode", status.equals("declined") ? "card_declined" : "014467");
    }

    private void payments(HttpExchange exchange) throws Exception {
        var path = exchange.getRequestURI().getPath().split("/");          // /internal/transactions/{id}[/resolution]
        var reference = path[3];
        if (exchange.getRequestMethod().equals("GET")) {
            record(exchange, "payments", "charge", reference, null);
            var charge = charges.get(reference);
            answer(exchange, charge == null ? 404 : 200, charge == null ? Map.of("code", "not-found") : charge);
            return;
        }
        var body = JSON.readTree(exchange.getRequestBody().readAllBytes());
        record(exchange, "payments", "resolution", reference, body);
        var asked = body.required("status").asString();
        var first = beforeResolution.remove(reference);
        if (first != null) {
            charges.computeIfPresent(reference, (id, c) -> new Charge(id, c.paymentIntent(), c.merchantId(), c.amount(),
                    c.currency(), first, "inquiry"));
        }
        var now = charges.computeIfPresent(reference, (id, c) -> !c.status().equals("pending") && !c.status().equals("unknown")
                ? c : new Charge(id, c.paymentIntent(), c.merchantId(), c.amount(), c.currency(), asked,
                        body.required("resolvedBy").asString()));
        if (now == null) {
            answer(exchange, 404, Map.of("code", "not-found"));
        } else if (now.status().equals(asked)) {
            answer(exchange, 200, now);
        } else {
            answer(exchange, 409, Map.of("code", "transaction-settled-differently", "status", 409,
                    "transactionStatus", now.status()));
        }
    }

    private void record(HttpExchange exchange, String service, String what, String reference, JsonNode body) {
        var headers = exchange.getRequestHeaders();
        calls.add(new Call(service, what, reference, body, headers.getFirst("traceparent"), headers.getFirst("X-Caller-Token")));
    }

    private static void answer(HttpExchange exchange, int status, Object body) throws IOException {
        var bytes = JSON.writeValueAsString(body).getBytes(UTF_8);
        exchange.getResponseHeaders().set("Content-Type", status < 400 ? "application/json" : "application/problem+json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }
}
