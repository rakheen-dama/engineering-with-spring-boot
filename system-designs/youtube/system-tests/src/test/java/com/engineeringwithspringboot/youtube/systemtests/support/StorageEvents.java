package com.engineeringwithspringboot.youtube.systemtests.support;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/**
 * Where RustFS sends bucket events in the tests: a relay in this JVM, on a port fixed before RustFS starts (it reads
 * its webhook targets once, at startup). Each system registers its bucket and its processing-service; the relay
 * forwards each event to the system whose bucket it names, answers RustFS with processing-service's status, and keeps
 * every event it delivered, so a test can deliver one again (episode 6: storage delivers at least once).
 */
public final class StorageEvents {

    public static final String TOKEN = "test-storage-events-token";
    public static final String TARGET_ARN = "arn:rustfs:sqs:us-east-1:tests:webhook";

    private static final Pattern BUCKET = Pattern.compile("\"bucket\"\\s*:\\s*\\{[^}]*?\"name\"\\s*:\\s*\"([^\"]+)\"");

    /** An event as delivered: its body, and processing-service's answer. */
    public record Delivery(String body, int status) {
    }

    private final HttpServer server;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final Map<String, URI> targets = new ConcurrentHashMap<>();
    private final Map<String, List<Delivery>> delivered = new ConcurrentHashMap<>();

    StorageEvents() {
        try {
            server = HttpServer.create(new InetSocketAddress("0.0.0.0", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/storage-events", exchange -> {
            var body = new String(exchange.getRequestBody().readAllBytes());
            var auth = exchange.getRequestHeaders().getFirst("Authorization");
            int status = forward(body, auth);
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        server.start();
    }

    int port() {
        return server.getAddress().getPort();
    }

    void register(String bucket, URI processing) {
        targets.put(bucket, processing);
    }

    void unregister(String bucket) {
        targets.remove(bucket);
    }

    /** Every event delivered for the bucket, in order. */
    public List<Delivery> delivered(String bucket) {
        return List.copyOf(delivered.getOrDefault(bucket, List.of()));
    }

    /** Delivers an event again, as storage would after a lost acknowledgement; returns processing-service's status. */
    public int redeliver(String body) {
        return forward(body, "Bearer " + TOKEN);
    }

    private int forward(String body, String auth) {
        var bucket = BUCKET.matcher(body);
        if (!bucket.find()) {
            return 400;
        }
        var target = targets.get(bucket.group(1));
        if (target == null) {
            return 204;     // a bucket no running system owns (a finished test class)
        }
        int status;
        try {
            var request = HttpRequest.newBuilder(target.resolve("/storage-events"))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .header("Authorization", auth == null ? "" : auth)
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            status = http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
        } catch (IOException e) {
            status = 503;       // processing-service is down: storage keeps the event and tries again
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            status = 503;
        }
        delivered.computeIfAbsent(bucket.group(1), b -> new CopyOnWriteArrayList<>()).add(new Delivery(body, status));
        return status;
    }
}
