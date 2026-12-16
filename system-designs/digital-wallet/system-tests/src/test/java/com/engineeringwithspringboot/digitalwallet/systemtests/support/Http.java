package com.engineeringwithspringboot.digitalwallet.systemtests.support;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Plain HTTP for the tests: any status comes back as a {@link Response}, never as an exception. */
public final class Http {

    public static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    /** A response: its status, its headers (first value each, lower-case names) and its body. */
    public record Response(int status, Map<String, String> headers, String text) {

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

        public String header(String name) {
            return headers.get(name.toLowerCase());
        }

        /** The SQL state a 5xx from the wallet reports ({@code 40001}, {@code 40P01}, ...), or null. */
        public String sqlState() {
            var json = json();
            return json == null ? null : json.path("error").path("sqlState").asString(null);
        }

        @Override
        public String toString() {
            return status + " " + text;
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
            var names = new LinkedHashMap<String, String>();
            response.headers().map().forEach((k, v) -> names.put(k.toLowerCase(), v.getFirst()));
            return new Response(response.statusCode(), names, response.body());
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

    public static Response get(URI uri, Map<String, String> headers) {
        return send("GET", uri, headers, null, Duration.ofSeconds(30));
    }

    public static Response post(URI uri, Map<String, String> headers, Object body) {
        return send("POST", uri, headers, body instanceof String s ? s : JSON.writeValueAsString(body), Duration.ofSeconds(30));
    }
}
