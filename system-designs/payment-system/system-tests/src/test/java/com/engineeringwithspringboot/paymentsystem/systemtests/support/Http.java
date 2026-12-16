package com.engineeringwithspringboot.paymentsystem.systemtests.support;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Plain HTTP for the tests: any status comes back as a {@link Response}, never as an exception. */
public final class Http {

    public static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    /** A response: its status, its body as text, and the body as JSON (null if it isn't). */
    public record Response(int status, String text) {

        public JsonNode json() {
            try {
                return text == null || text.isBlank() ? null : JSON.readTree(text);
            } catch (RuntimeException e) {
                return null;
            }
        }

        public JsonNode ok() {
            if (status / 100 != 2) {
                throw new AssertionError("expected 2xx, got " + status + ": " + text);
            }
            return json();
        }
    }

    private Http() {
    }

    public static Response send(String method, URI uri, Map<String, String> headers, String body, Duration timeout) {
        var request = HttpRequest.newBuilder(uri).timeout(timeout)
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        headers.forEach(request::header);
        try {
            var response = CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofString());
            return new Response(response.statusCode(), response.body());
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(method + " " + uri + " failed", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    public static Response get(URI uri) {
        return send("GET", uri, Map.of(), null, Duration.ofSeconds(30));
    }

    public static Response post(URI uri, Object body) {
        return send("POST", uri, Map.of(), body instanceof String s ? s : JSON.writeValueAsString(body), Duration.ofSeconds(30));
    }

    public static String json(Object value) {
        return JSON.writeValueAsString(value);
    }
}
