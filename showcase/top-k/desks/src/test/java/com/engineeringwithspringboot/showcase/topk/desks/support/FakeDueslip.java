package com.engineeringwithspringboot.showcase.topk.desks.support;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Dueslip, from what its contracts promise to those outside: it counts each request once, by desk, key and loans, and shows
 * the boards. What day it is and where, a test can say. A test can have it fail, or count wrong.
 */
public final class FakeDueslip implements AutoCloseable {

    /** One arrival. */
    public record Request(String desk, String key, String pass, String body, Instant at) {
    }

    /** @param loanedAt when, by the desk */
    private record Counted(String titleId, Instant loanedAt) {
    }

    /** What to do with an arrival instead of counting and a 202; null: as usual. */
    public interface Mood {
        Integer status(Request request, int arrival);
    }

    private static final JsonMapper JSON = JsonMapper.shared();

    public final List<Request> requests = new CopyOnWriteArrayList<>();
    /** Added to what a board says about a title, by window and title: a mistake. */
    public final Map<String, Long> mistakes = new ConcurrentHashMap<>();
    /** Titles that others handed in, by title: they are on every board. */
    public final Map<String, Long> others = new ConcurrentHashMap<>();
    public final AtomicInteger atOnce = new AtomicInteger();
    public final AtomicInteger mostAtOnceForOneDesk = new AtomicInteger();
    public volatile Mood mood = (request, arrival) -> null;
    /** Counting stands still at this moment. */
    public volatile Instant stuckAt;
    /** The moment of the last publication, which today and this month go by; null: now. */
    public volatile Instant publishedAt;
    /** The network's. */
    public volatile ZoneId zone = ZoneOffset.UTC;
    /** A repeat counts again, as it must not. */
    public volatile boolean countsRepeats;
    public volatile boolean boardsAway;

    private final Map<String, Long> opening;
    private final Set<String> seen = new HashSet<>();
    private final List<Counted> counted = new CopyOnWriteArrayList<>();
    private final Map<String, AtomicInteger> perDesk = new ConcurrentHashMap<>();
    private final HttpServer server;

    public FakeDueslip(Map<String, Long> opening) {
        this.opening = opening;
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 256);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/v1/loans", this::handIn);
        server.createContext("/v1/board/", this::board);
        server.start();
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** How many loans it has counted. */
    public int counted() {
        return counted.size();
    }

    public List<Request> with(Predicate<Request> which) {
        return requests.stream().filter(which).toList();
    }

    private void handIn(HttpExchange exchange) throws IOException {
        var pass = exchange.getRequestHeaders().getFirst("Authorization").substring("Bearer ".length());
        var request = new Request(pass.split("\\.")[0], exchange.getRequestHeaders().getFirst("Idempotency-Key"), pass,
                new String(exchange.getRequestBody().readAllBytes(), UTF_8), Instant.now());
        requests.add(request);
        var mine = perDesk.computeIfAbsent(request.desk(), d -> new AtomicInteger());
        mostAtOnceForOneDesk.accumulateAndGet(mine.incrementAndGet(), Math::max);
        atOnce.incrementAndGet();
        try {
            var status = mood.status(request, requests.size());
            if (status == null) {
                count(request);
                answer(exchange, 202, "{\"accepted\":1,\"acceptedAt\":\"" + Times.text(Instant.now()) + "\"}");
            } else if (status == 0) {
                exchange.close();                                                       // the line breaks
            } else if (status < 0) {
                count(request);
                exchange.close();                                                       // it breaks after everything was recorded
            } else {
                answer(exchange, status, "{\"status\":" + status + ",\"code\":\"a-code\",\"detail\":\"no\"}");
            }
        } finally {
            atOnce.decrementAndGet();
            mine.decrementAndGet();
        }
    }

    private synchronized void count(Request request) {
        if (seen.add(request.desk() + request.key() + request.body()) || countsRepeats) {
            JsonNode loans = JSON.readTree(request.body()).get("loans");
            loans.forEach(loan -> counted.add(new Counted(loan.get("titleId").asString(), Instant.parse(loan.get("loanedAt").asString()))));
        }
    }

    private synchronized void board(HttpExchange exchange) throws IOException {
        if (boardsAway) {
            answer(exchange, 503, "{\"code\":\"figures-unavailable\"}");
            return;
        }
        var window = exchange.getRequestURI().getPath().substring("/v1/board/".length());
        var now = Instant.now();
        var day = LocalDate.ofInstant(publishedAt == null ? now : publishedAt, zone);
        var start = switch (window) {
            case "today" -> day.atStartOfDay(zone).toInstant();
            case "this-month" -> day.withDayOfMonth(1).atStartOfDay(zone).toInstant();
            default -> null;
        };
        var end = switch (window) {
            case "today" -> day.plusDays(1).atStartOfDay(zone).toInstant();
            case "this-month" -> day.withDayOfMonth(1).plusMonths(1).atStartOfDay(zone).toInstant();
            default -> null;
        };
        var loans = new HashMap<String, Long>(others);
        if (window.equals("ever")) {
            loans.putAll(opening);
        }
        counted.stream().filter(loan -> start == null || !loan.loanedAt().isBefore(start) && loan.loanedAt().isBefore(end))
                .forEach(loan -> loans.merge(loan.titleId(), 1L, Long::sum));
        mistakes.forEach((where, more) -> {
            if (where.startsWith(window + " ")) {
                loans.merge(where.substring(window.length() + 1), more, Long::sum);
            }
        });
        var listed = loans.entrySet().stream().filter(title -> title.getValue() > 0)
                .sorted(Comparator.comparing((Map.Entry<String, Long> title) -> -title.getValue()).thenComparing(Map.Entry::getKey)).limit(1_000)
                .map(title -> "{\"rank\":1,\"titleId\":\"" + title.getKey() + "\",\"title\":null,\"author\":null,\"loans\":" + title.getValue() + "}")
                .collect(Collectors.joining(","));
        answer(exchange, 200, "{\"window\":\"" + window + "\",\"start\":" + text(start) + ",\"end\":" + text(end) + ",\"revision\":1,\"countedUpTo\":"
                + text(stuckAt == null ? now : stuckAt) + ",\"titles\":[" + listed + "],\"somethingNew\":true}");
    }

    private static String text(Instant time) {
        return time == null ? "null" : "\"" + Times.text(time) + "\"";
    }

    private static void answer(HttpExchange exchange, int status, String body) throws IOException {
        var bytes = body.getBytes(UTF_8);
        exchange.getResponseHeaders().add("Content-Type", status < 400 ? "application/json" : "application/problem+json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
