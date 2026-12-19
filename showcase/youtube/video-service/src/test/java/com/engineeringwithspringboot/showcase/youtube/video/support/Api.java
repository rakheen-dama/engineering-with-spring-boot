package com.engineeringwithspringboot.showcase.youtube.video.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** video-service as the gateway calls it for somebody, or as processing-service does. */
public final class Api {

    public static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    public record Reply(int status, HttpHeaders headers, JsonNode body) {

        public String code() {
            return body == null ? null : body.path("code").asString(null);
        }

        public String text(String field) {
            return body.path(field).isNull() ? null : body.path(field).asString();
        }

        public List<String> facts() {
            return body.required("facts").valueStream().map(f -> f.required("key").asString()).toList();
        }

        public String fact(String key) {
            return body.required("facts").valueStream().filter(f -> f.required("key").asString().equals(key))
                    .map(f -> f.required("text").asString()).findFirst().orElse(null);
        }

        public List<Integer> numbers(String field) {
            return body.required(field).valueStream().map(JsonNode::asInt).toList();
        }
    }

    private final String base;

    public Api(int port) {
        this.base = "http://127.0.0.1:" + port;
    }

    public Reply get(String person, String path) {
        return send("GET", VideoTest.GATEWAY, person, path, null);
    }

    public Reply post(String person, String path, String body) {
        return send("POST", VideoTest.GATEWAY, person, path, body);
    }

    /** With an {@code Idempotency-Key}. */
    public Reply post(String person, String path, String body, String key) {
        return send("POST", VideoTest.GATEWAY, person, path, body, "Idempotency-Key", key);
    }

    public Reply put(String person, String path, String body) {
        return send("PUT", VideoTest.GATEWAY, person, path, body);
    }

    public Reply delete(String person, String path) {
        return send("DELETE", VideoTest.GATEWAY, person, path, null);
    }

    public Reply clip(String person, UUID clip) {
        return get(person, "/api/clips/" + clip);
    }

    public Reply report(String person, UUID clip, long viewing, long order, double position) {
        return put(person, "/api/clips/" + clip + "/position",
                "{\"viewing\":%d,\"order\":%d,\"position\":%s}".formatted(viewing, order, position));
    }

    public Reply start(UUID clip) {
        return start(clip, "the-first-run");
    }

    public Reply start(UUID clip, String run) {
        return internal("POST", "/internal/clips/" + clip + "/start", "{\"run\":\"" + run + "\"}");
    }

    public Reply waiting(String after) {
        return internal("GET", "/internal/clips/waiting" + (after == null ? "" : "?after=" + after), null);
    }

    public Reply published(UUID clip, String body) {
        return internal("PUT", "/internal/clips/" + clip + "/published", body);
    }

    public Reply refused(UUID clip, String body) {
        return internal("PUT", "/internal/clips/" + clip + "/refused", body);
    }

    public Reply internal(String method, String path, String body) {
        return send(method, VideoTest.PROCESSING, null, path, body);
    }

    private Reply send(String method, String token, String person, String path, String body, String... headers) {
        var request = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(30))
                .header("X-Caller-Token", token)
                .method(method, body == null ? BodyPublishers.noBody() : BodyPublishers.ofString(body));
        if (person != null) {
            request.header("X-User-Id", person);
        }
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        if (headers.length > 0) {
            request.headers(headers);
        }
        try {
            var response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
            return new Reply(response.statusCode(), response.headers(),
                    response.body().isEmpty() ? null : JSON.readTree(response.body()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
