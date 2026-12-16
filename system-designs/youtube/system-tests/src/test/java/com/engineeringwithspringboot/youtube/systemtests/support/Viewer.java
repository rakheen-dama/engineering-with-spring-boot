package com.engineeringwithspringboot.youtube.systemtests.support;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * A viewer's HTTP client for media (playlists, segments, files): fetches whole responses, and counts the requests
 * that reached the origin. A response from the edge says whether it came from its cache ({@code X-Cache-Status:
 * HIT}); anything else (a miss, or a response straight from storage) was a request to the origin.
 */
public final class Viewer {

    /** One fetched URL: its status, body and the edge's cache status (null if it didn't come through the edge). */
    public record Fetched(String url, int status, byte[] body, String cacheStatus) {

        public boolean fromOrigin() {
            return !"HIT".equals(cacheStatus);
        }

        public String text() {
            return new String(body);
        }
    }

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    private final AtomicLong originRequests = new AtomicLong();
    private final List<Fetched> fetched = new java.util.concurrent.CopyOnWriteArrayList<>();

    public Fetched get(String url) {
        try {
            var response = HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            var result = new Fetched(url, response.statusCode(), response.body(),
                    response.headers().firstValue("X-Cache-Status").orElse(null));
            if (result.fromOrigin()) {
                originRequests.incrementAndGet();
            }
            fetched.add(result);
            return result;
        } catch (IOException e) {
            throw new IllegalStateException("GET " + url, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** Fetches and fails unless the answer is 200. */
    public Fetched ok(String url) {
        var result = get(url);
        if (result.status() != 200) {
            throw new IllegalStateException("GET " + url + " -> " + result.status() + " " + result.text());
        }
        return result;
    }

    /** Requests that reached the origin (object storage). */
    public long originRequests() {
        return originRequests.get();
    }

    public List<Fetched> fetched() {
        return new ArrayList<>(fetched);
    }
}
