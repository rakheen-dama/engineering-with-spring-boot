package com.engineeringwithspringboot.showcase.uber.ride.support;

import static org.assertj.core.api.Assertions.assertThat;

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

    public static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    public record Reply(int status, HttpHeaders headers, JsonNode body) {

        public String code() {
            return body == null ? null : body.path("code").asString(null);
        }

        public Reply ok() {
            assertThat(status).as("%s", body).isBetween(200, 299);
            return this;
        }

        public String text(String field) {
            return body.required(field).isNull() ? null : body.required(field).asString();
        }

        /** The text of a fact, or null. */
        public String fact(String key) {
            return body.required("facts").valueStream().filter(fact -> fact.required("key").asString().equals(key))
                    .map(fact -> fact.required("text").asString()).findFirst().orElse(null);
        }
    }

    private final String base;

    public Api(int port) {
        this.base = "http://127.0.0.1:" + port;
    }

    public Reply get(String who, String path) {
        return send("GET", RideTest.GATEWAY, who, path, null);
    }

    public Reply post(String who, String path, String body) {
        return send("POST", RideTest.GATEWAY, who, path, body);
    }

    public Reply put(String who, String path, String body) {
        return send("PUT", RideTest.GATEWAY, who, path, body);
    }

    /** As matching-service. */
    public Reply internal(String method, String path, String body) {
        return send(method, RideTest.MATCHING, null, path, body);
    }

    public Reply send(String method, String token, String who, String path, String body, String... headers) {
        var request = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(30))
                .method(method, body == null ? BodyPublishers.noBody() : BodyPublishers.ofString(body));
        if (token != null) {
            request.header("X-Caller-Token", token);
        }
        if (who != null) {
            request.header("X-User-Id", who);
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
