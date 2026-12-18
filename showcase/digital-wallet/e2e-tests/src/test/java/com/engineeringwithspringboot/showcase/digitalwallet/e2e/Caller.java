package com.engineeringwithspringboot.showcase.digitalwallet.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Somebody at the public API, as the UI is: a person or a shop, the operator, or nobody yet. */
record Caller(String url, String actingAs, String handle) {

    private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private static final JsonMapper JSON = JsonMapper.shared();

    static Caller nobody(String url) {
        return new Caller(url, null, null);
    }

    static Caller operator(String url) {
        return new Caller(url, "operator", null);
    }

    Caller open(String handle, String name) {
        var person = post(201, "/api/people", Map.of("handle", handle, "name", name, "kind", "person"));
        return new Caller(url, person.required("userId").asString(), handle);
    }

    JsonNode get(String path) {
        return send(200, request(path).GET());
    }

    JsonNode post(int expected, String path, Object body) {
        return send(expected, request(path).header("Idempotency-Key", UUID.randomUUID().toString())
                .header("Content-Type", "application/json").POST(BodyPublishers.ofString(JSON.writeValueAsString(body))));
    }

    long balance() {
        return get("/api/wallet").required("balance").asLong();
    }

    String link(String testToken) {
        return post(201, "/api/payment-methods", Map.of("testToken", testToken)).required("id").asString();
    }

    List<String> told() {
        return get("/api/notifications").required("items").valueStream().map(n -> n.required("text").asString()).toList();
    }

    private HttpRequest.Builder request(String path) {
        var request = HttpRequest.newBuilder(URI.create(url + path)).timeout(Duration.ofSeconds(30));
        return actingAs == null ? request : request.header("X-Acting-As", actingAs);
    }

    private static JsonNode send(int expected, HttpRequest.Builder request) {
        try {
            var response = HTTP.send(request.build(), BodyHandlers.ofString());
            assertThat(response.statusCode()).as("%s: %s", response.request().uri(), response.body()).isEqualTo(expected);
            return JSON.readTree(response.body());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
