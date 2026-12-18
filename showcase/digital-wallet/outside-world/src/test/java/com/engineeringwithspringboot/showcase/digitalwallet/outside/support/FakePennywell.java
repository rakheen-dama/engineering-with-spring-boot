package com.engineeringwithspringboot.showcase.digitalwallet.outside.support;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Pennywell as its public API describes it (contracts/openapi/public-api.yaml), as small as the crowd and the network
 * need it: people, balances, transfers by key, top-ups, and the address for the network's events.
 */
public final class FakePennywell {

    /** An event as it arrived. */
    public record Received(String signature, String body, String id, String reference) {
    }

    private static final class Account {
        final String userId = Ids.next("usr_");
        final String handle;
        final String kind;
        long balance;

        Account(String handle, String kind) {
            this.handle = handle;
            this.kind = kind;
        }
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final HttpServer server;
    private final Map<String, Account> accounts = new LinkedHashMap<>();        // all of this: synchronized on it
    private final Map<String, String> movements = new LinkedHashMap<>();        // user and key -> movement id
    private final Map<String, String> topUps = new LinkedHashMap<>();           // id -> status
    private final AtomicInteger underWay = new AtomicInteger();
    private final AtomicInteger mostAtOnce = new AtomicInteger();

    public final List<Received> events = new CopyOnWriteArrayList<>();
    public final List<String> traceparents = new CopyOnWriteArrayList<>();
    /** Nothing behind the gateway answers: 502, and nothing is done. */
    public volatile boolean away;
    /** Every so many transfers are done, and then the connection breaks; 0 for none. */
    public volatile int loseEvery;
    public volatile String topUpsEnd = "credited";
    public volatile int eventsAnswer = 204;
    private final AtomicInteger transfers = new AtomicInteger();

    public FakePennywell() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 256);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::handle);
        server.start();
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public synchronized void open(String handle, String kind, long balance) {
        var account = new Account(handle, kind);
        account.balance = balance;
        accounts.put(handle, account);
    }

    public synchronized long balance(String handle) {
        return accounts.get(handle).balance;
    }

    public synchronized void give(String handle, long amount) {
        accounts.get(handle).balance += amount;
    }

    public synchronized int movements() {
        return movements.size();
    }

    public synchronized int topUps() {
        return topUps.size();
    }

    public synchronized List<String> handles() {
        return List.copyOf(accounts.keySet());
    }

    public int mostTransfersAtOnce() {
        return mostAtOnce.get();
    }

    public synchronized void reset() {
        accounts.clear();
        movements.clear();
        topUps.clear();
        events.clear();
        traceparents.clear();
        mostAtOnce.set(0);
        transfers.set(0);
        away = false;
        loseEvery = 0;
        topUpsEnd = "credited";
        eventsAnswer = 204;
    }

    private void handle(HttpExchange http) throws IOException {
        try (http) {
            var path = http.getRequestURI().getPath();
            var body = new String(http.getRequestBody().readAllBytes(), UTF_8);
            if (path.equals("/webhooks/payments")) {
                var event = JSON.readTree(body);
                events.add(new Received(http.getRequestHeaders().getFirst("Network-Signature"), body,
                        event.path("id").asString(), event.at("/data/object/reference").asString()));
                http.sendResponseHeaders(eventsAnswer, -1);
                return;
            }
            if (away) {
                answer(http, 502, Map.of("code", "upstream-unavailable"));
                return;
            }
            if (path.equals("/api/transfers")) {
                transfer(http, JSON.readTree(body));
                return;
            }
            answerTo(http, path, body.isEmpty() ? null : JSON.readTree(body));
        }
    }

    private void transfer(HttpExchange http, JsonNode body) throws IOException {
        mostAtOnce.accumulateAndGet(underWay.incrementAndGet(), Math::max);
        traceparents.add(http.getRequestHeaders().getFirst("traceparent"));
        try {
            Thread.sleep(5);                                                  // a real wallet takes about this long
            int status = move(http.getRequestHeaders().getFirst("X-Acting-As"),
                    http.getRequestHeaders().getFirst("Idempotency-Key"), body.path("to").asString(),
                    body.path("amount").asLong());
            int every = loseEvery;
            if (every > 0 && transfers.incrementAndGet() % every == 0) {
                return;                                                       // closed without a word
            }
            answer(http, status, status == 422 ? Map.of("code", "insufficient-funds") : Map.of("replayed", status == 200));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            underWay.decrementAndGet();
        }
    }

    private synchronized int move(String userId, String key, String to, long amount) {
        var payer = byUser(userId);
        if (key == null || payer == null || !accounts.containsKey(to)) {
            return 400;
        }
        if (movements.containsKey(userId + " " + key)) {
            return 200;
        }
        if (payer.balance < amount) {
            return 422;
        }
        payer.balance -= amount;
        accounts.get(to).balance += amount;
        movements.put(userId + " " + key, Ids.next("mv_"));
        return 201;
    }

    private synchronized void answerTo(HttpExchange http, String path, JsonNode body) throws IOException {
        var user = byUser(http.getRequestHeaders().getFirst("X-Acting-As"));
        switch (path) {
            case "/api/switcher/people" -> {
                var q = http.getRequestURI().getQuery().substring(2);
                var found = new ArrayList<Map<String, String>>();
                accounts.values().stream().filter(a -> a.handle.startsWith(q)).sorted((a, b) -> a.handle.length() - b.handle.length())
                        .forEach(a -> found.add(Map.of("userId", a.userId, "handle", a.handle, "kind", a.kind)));
                answer(http, 200, Map.of("items", found));
            }
            case "/api/people" -> {
                var handle = body.path("handle").asString();
                if (accounts.containsKey(handle)) {
                    answer(http, 409, Map.of("code", "handle-taken"));
                    return;
                }
                open(handle, body.path("kind").asString(), 0);
                answer(http, 201, Map.of("userId", accounts.get(handle).userId));
            }
            case "/api/wallet" -> answer(http, user == null ? 401 : 200, user == null ? Map.of() : Map.of("balance", user.balance));
            case "/api/payment-methods" -> answer(http, 201, Map.of("id", "pm_1"));
            case "/api/top-ups" -> {
                var id = Ids.next("tu_");
                topUps.put(id, topUpsEnd);
                if (topUpsEnd.equals("credited")) {
                    user.balance += body.path("amount").asLong();
                }
                answer(http, 202, Map.of("id", id, "status", "pending"));
            }
            default -> answer(http, 200, Map.of("status", topUps.get(path.substring("/api/top-ups/".length()))));
        }
    }

    private Account byUser(String userId) {
        return accounts.values().stream().filter(a -> a.userId.equals(userId)).findFirst().orElse(null);
    }

    private static void answer(HttpExchange http, int status, Map<String, ?> body) throws IOException {
        var bytes = JSON.writeValueAsBytes(body);
        http.getResponseHeaders().set("Content-Type", status < 400 ? "application/json" : "application/problem+json");
        http.sendResponseHeaders(status, bytes.length);
        http.getResponseBody().write(bytes);
    }
}
