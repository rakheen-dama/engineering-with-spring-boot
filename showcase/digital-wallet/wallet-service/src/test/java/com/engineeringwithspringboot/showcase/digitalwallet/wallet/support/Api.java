package com.engineeringwithspringboot.showcase.digitalwallet.wallet.support;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The service over HTTP, as the gateway and funding-service call it. Every answer is held against the contract. */
public final class Api {

    public record Reply(int status, JsonNode json, String text, HttpResponse<String> response) {

        /** {@code /movement/id}, as text. */
        public String get(String pointer) {
            return json.at(pointer).asString();
        }

        public long number(String pointer) {
            return json.at(pointer).asLong();
        }
    }

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final int port;

    public Api(int port) {
        this.port = port;
    }

    /** For the gateway, on behalf of a user id, of {@code operator}, or of nobody (null). */
    public Reply get(String path, String userId) {
        return call("GET", path, null, headers(WalletTest.GATEWAY, userId, null));
    }

    public Reply post(String path, String userId, String key, String body) {
        return call("POST", path, body, headers(WalletTest.GATEWAY, userId, key));
    }

    /** For funding-service. */
    public Reply internal(String path) {
        return call("GET", path, null, headers(WalletTest.FUNDING, null, null));
    }

    public Reply internal(String path, String key, String body) {
        return call("POST", path, body, headers(WalletTest.FUNDING, null, key));
    }

    public static Map<String, String> headers(String token, String userId, String key) {
        var headers = new HashMap<String, String>();
        headers.put("X-Caller-Token", token);
        if (userId != null) {
            headers.put("X-User-Id", userId);
        }
        if (key != null) {
            headers.put("Idempotency-Key", key);
        }
        return headers;
    }

    public Reply call(String method, String path, String body, Map<String, String> headers) {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(40))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        headers.forEach(request::header);
        try {
            var response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
            var json = JSON.readTree(response.body());
            Contract.check(method, request.build().uri().getRawPath(), response.statusCode(), json);
            return new Reply(response.statusCode(), json, response.body(), response);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
