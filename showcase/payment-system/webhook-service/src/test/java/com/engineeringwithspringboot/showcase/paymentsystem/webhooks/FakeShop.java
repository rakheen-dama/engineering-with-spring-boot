package com.engineeringwithspringboot.showcase.paymentsystem.webhooks;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Shops' servers: one path each, with the answers to give in order (the last one repeats; 200 unless told). */
public final class FakeShop {

    public record Received(String path, Headers headers, String body) {
        public String eventId() {
            return headers.getFirst("Copperbell-Event-Id");
        }
    }

    private final HttpServer server;
    private final List<Received> received = new CopyOnWriteArrayList<>();
    private final Map<String, List<Integer>> answers = new ConcurrentHashMap<>();
    private final Map<String, CountDownLatch> held = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> underWay = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> peak = new ConcurrentHashMap<>();

    public FakeShop() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 256);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", exchange -> {
            var path = exchange.getRequestURI().getPath();
            var body = new String(exchange.getRequestBody().readAllBytes(), UTF_8);
            var now = underWay.computeIfAbsent(path, p -> new AtomicInteger());
            peak.computeIfAbsent(path, p -> new AtomicInteger()).accumulateAndGet(now.incrementAndGet(), Math::max);
            int nth;
            synchronized (received) {
                nth = received(path).size();
                received.add(new Received(path, exchange.getRequestHeaders(), body));
            }
            try {
                var hold = held.get(path);
                if (hold != null) {
                    hold.await(20, TimeUnit.SECONDS);
                }
                var script = answers.getOrDefault(path, List.of(200));
                exchange.sendResponseHeaders(script.get(Math.min(nth, script.size() - 1)), -1);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                now.decrementAndGet();
                exchange.close();
            }
        });
        server.start();
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public void answers(String path, Integer... statuses) {
        answers.put(path, List.of(statuses));
    }

    /** Requests to this path get no answer until the latch opens. */
    public CountDownLatch hold(String path) {
        var latch = new CountDownLatch(1);
        held.put(path, latch);
        return latch;
    }

    public List<Received> received(String path) {
        return received.stream().filter(r -> r.path().equals(path)).toList();
    }

    public int mostAtOnce(String path) {
        return peak.getOrDefault(path, new AtomicInteger()).get();
    }
}
