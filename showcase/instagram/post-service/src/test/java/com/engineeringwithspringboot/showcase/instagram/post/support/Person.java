package com.engineeringwithspringboot.showcase.instagram.post.support;

import static org.assertj.core.api.Assertions.assertThat;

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

/** Somebody who posts, through the gateway; and processing-service at work on what they sent. */
public record Person(String id, Api api) {

    public static final String FINGERPRINT = "0123456789abcdef".repeat(4);
    public static final int PART = 5 * 1024 * 1024;
    private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    public static String file(String kind, String caption, long bytes) {
        return "{\"kind\":\"%s\",\"caption\":\"%s\",\"sizeBytes\":%d,\"fingerprint\":\"%s\"}".formatted(kind, caption, bytes, FINGERPRINT);
    }

    public static String newKey() {
        return UUID.randomUUID().toString();
    }

    public Api.Reply announce(String key, String file) {
        return api.sendWithKey(id, key, "/api/drafts", file);
    }

    /** A new draft, {@code uploading}. */
    public String draft(String kind, long bytes) {
        var answer = announce(newKey(), file(kind, "A caption", bytes));
        assertThat(answer.status()).as("%s", answer.body()).isEqualTo(201);
        return answer.text("id");
    }

    public Api.Reply get(String draft) {
        return api.get(id, "/api/drafts/" + draft);
    }

    public Api.Reply upload(String draft) {
        return api.get(id, "/api/drafts/" + draft + "/upload");
    }

    public Api.Reply addresses(String draft, String fingerprint, Integer... parts) {
        return api.post(id, "/api/drafts/" + draft + "/addresses", "{\"fingerprint\":\"" + fingerprint + "\",\"parts\":["
                + List.of(parts).stream().map(Object::toString).collect(Collectors.joining(",")) + "]}");
    }

    /** The part's bytes go to the door; its ETag comes back. */
    public String send(String draft, int part, int bytes) {
        var answer = addresses(draft, FINGERPRINT, part);
        assertThat(answer.status()).as("%s", answer.body()).isEqualTo(200);
        var stored = http("PUT", answer.body().at("/items/0/url").asString(), bytes);
        assertThat(stored.statusCode()).as(stored.body()).isEqualTo(200);
        return stored.headers().firstValue("ETag").orElseThrow();
    }

    public Api.Reply report(String draft, int part, String etag) {
        return api.send("PUT", Api.GATEWAY, id, "/api/drafts/" + draft + "/parts/" + part, "{\"etag\":\"" + etag.replace("\"", "\\\"") + "\"}");
    }

    public Api.Reply finish(String draft) {
        return api.post(id, "/api/drafts/" + draft + "/finish", null);
    }

    public Api.Reply discard(String draft) {
        return api.send("DELETE", Api.GATEWAY, id, "/api/drafts/" + draft, null);
    }

    /** A photo of one part that is in storage in full, {@code uploading} still. */
    public String sent() {
        var draft = draft("photo", 1000);
        send(draft, 1, 1000);
        return draft;
    }

    /** The same, {@code uploaded}. */
    public String uploaded() {
        var draft = sent();
        var answer = finish(draft);
        assertThat(answer.text("status")).as("%s", answer.body()).isEqualTo("uploaded");
        return draft;
    }

    /** The same, {@code processing}. */
    public String processing() {
        var draft = uploaded();
        assertThat(start(draft, "run-1").body().required("start").asBoolean()).isTrue();
        return draft;
    }

    /** The same, {@code posted}: the post's id. */
    public String post() {
        return ready(processing()).text("postId");
    }

    public Api.Reply start(String draft, String run) {
        return api.send("POST", PostTest.PROCESSING, null, "/internal/drafts/" + draft + "/start", "{\"run\":\"" + run + "\"}");
    }

    public Api.Reply ready(String draft) {
        return ready(draft, "ready-photo");
    }

    public Api.Reply ready(String draft, String example) {
        return api.send("PUT", PostTest.PROCESSING, null, "/internal/drafts/" + draft + "/ready", Contract.example(example));
    }

    public Api.Reply refused(String draft, String reason) {
        return api.send("PUT", PostTest.PROCESSING, null, "/internal/drafts/" + draft + "/refused", "{\"reason\":\"" + reason + "\",\"text\":\"Because.\"}");
    }

    public static HttpResponse<String> http(String method, String address, int bytes) {
        try {
            return HTTP.send(HttpRequest.newBuilder(URI.create(address)).timeout(Duration.ofSeconds(30))
                    .method(method, BodyPublishers.ofByteArray(new byte[bytes])).build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
