package com.engineeringwithspringboot.showcase.instagram.post.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.time.Duration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The service as the gateway calls it for somebody. */
public final class Api {

    /** What the gateway shows this service in every test. */
    public static final String GATEWAY = "test-token-gateway";
    public static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    public record Reply(int status, HttpHeaders headers, JsonNode body) {

        public String code() {
            return body == null ? null : body.path("code").asString(null);
        }

        public String text(String field) {
            return body.required(field).asString();
        }
    }

    private final String base;

    public Api(int port) {
        this.base = "http://127.0.0.1:" + port;
    }

    public Reply get(String who, String path) {
        return send("GET", GATEWAY, who, path, null);
    }

    public Reply post(String who, String path, String body) {
        return send("POST", GATEWAY, who, path, body);
    }

    public Reply send(String method, String token, String who, String path, String body) {
        return send(method, token, who, null, path, body);
    }

    public Reply sendWithKey(String who, String key, String path, String body) {
        return send("POST", GATEWAY, who, key, path, body);
    }

    private Reply send(String method, String token, String who, String key, String path, String body) {
        var request = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(30))
                .method(method, body == null ? BodyPublishers.noBody() : BodyPublishers.ofString(body));
        if (token != null) {
            request.header("X-Caller-Token", token);
        }
        if (who != null) {
            request.header("X-User-Id", who);
        }
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        if (body != null) {
            request.header("Content-Type", "application/json");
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
