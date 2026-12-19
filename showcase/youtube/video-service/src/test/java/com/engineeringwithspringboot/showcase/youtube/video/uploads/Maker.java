package com.engineeringwithspringboot.showcase.youtube.video.uploads;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.youtube.video.support.Api;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;

/** A maker's browser: announces files, sends their parts through the upload door, and reports them. */
final class Maker {

    static final String FINGERPRINT = "0f".repeat(32);
    private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    final String name;
    private final Api api;

    Maker(String name, Api api) {
        this.name = name;
        this.api = api;
    }

    static String file(String title, long bytes) {
        return "{\"title\":\"%s\",\"summary\":\"How it is done\",\"sizeBytes\":%d,\"fingerprint\":\"%s\"}"
                .formatted(title, bytes, FINGERPRINT);
    }

    UUID open(long bytes) {
        var answer = api.post(name, "/api/uploads", file("A new clip", bytes));
        assertThat(answer.status()).as("%s", answer.body()).isEqualTo(201);
        return UUID.fromString(answer.text("clipId"));
    }

    Api.Reply addresses(UUID clip, String fingerprint, Integer... parts) {
        return api.post(name, path(clip) + "/addresses", "{\"fingerprint\":\"" + fingerprint + "\",\"parts\":["
                + List.of(parts).stream().map(Object::toString).collect(Collectors.joining(",")) + "]}");
    }

    String address(UUID clip, int part) {
        var answer = addresses(clip, FINGERPRINT, part);
        assertThat(answer.status()).as("%s", answer.body()).isEqualTo(200);
        return answer.body().at("/items/0/url").asString();
    }

    /** The part's bytes go to the door; its ETag comes back. */
    String send(UUID clip, int part, int bytes) {
        var answer = http("PUT", address(clip, part), bytes);
        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(200);
        return answer.headers().firstValue("ETag").orElseThrow();
    }

    Api.Reply report(UUID clip, int part, String etag) {
        return api.put(name, path(clip) + "/parts/" + part, "{\"etag\":\"" + etag.replace("\"", "\\\"") + "\"}");
    }

    Api.Reply state(UUID clip) {
        return api.get(name, path(clip));
    }

    Api.Reply finish(UUID clip) {
        return api.post(name, path(clip) + "/finish", null);
    }

    Api.Reply discard(UUID clip) {
        return api.delete(name, path(clip));
    }

    JsonNode onTheBench(UUID clip) {
        return api.get(name, "/api/bench/clips?limit=50").body().required("items").valueStream()
                .filter(c -> c.required("id").asString().equals(clip.toString())).findFirst().orElse(null);
    }

    static HttpResponse<String> http(String method, String address, int bytes) {
        try {
            return HTTP.send(HttpRequest.newBuilder(URI.create(address)).timeout(Duration.ofSeconds(30))
                    .method(method, BodyPublishers.ofByteArray(new byte[bytes])).build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String path(UUID clip) {
        return "/api/uploads/" + clip;
    }
}
