package com.engineeringwithspringboot.showcase.youtube.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Somebody at the public API, as the page is; and the two other addresses the page talks to. */
record Caller(String url, String actingAs) {

    private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5)).build();
    private static final JsonMapper JSON = JsonMapper.shared();

    JsonNode get(String path) {
        return ask(200, "GET", path, null);
    }

    JsonNode ask(int expected, String method, String path, Map<String, ?> body) {
        var request = HttpRequest.newBuilder(URI.create(url + path)).header("X-Acting-As", actingAs)
                .method(method, body == null ? BodyPublishers.noBody() : BodyPublishers.ofString(JSON.writeValueAsString(body)));
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        var response = send(request);
        assertThat(response.statusCode()).as("%s %s: %s", method, path, new String(response.body())).isEqualTo(expected);
        return JSON.readTree(response.body());
    }

    /** At a signed address: no headers of ours, nobody named. */
    static HttpResponse<byte[]> at(String address, String method, BodyPublisher body) {
        return send(HttpRequest.newBuilder(URI.create(address)).method(method, body));
    }

    static HttpResponse<byte[]> at(String address) {
        return at(address, "GET", BodyPublishers.noBody());
    }

    private static HttpResponse<byte[]> send(HttpRequest.Builder request) {
        try {
            return HTTP.send(request.timeout(Duration.ofSeconds(30)).build(), BodyHandlers.ofByteArray());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
