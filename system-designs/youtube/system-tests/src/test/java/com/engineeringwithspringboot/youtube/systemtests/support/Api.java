package com.engineeringwithspringboot.youtube.systemtests.support;

import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.awaitility.Awaitility.await;

/** A client of the public API, through the gateway. Errors throw with the status and body. */
public final class Api {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final RestClient http;

    public Api(URI gateway) {
        this.http = RestClient.builder().baseUrl(gateway.toString()).build();
    }

    public JsonNode create(String title, long sizeBytes, String contentType) {
        return send(http.post().uri("/videos")
                .body(Map.of("title", title, "sizeBytes", sizeBytes, "contentType", contentType)), "POST /videos");
    }

    public JsonNode video(UUID id) {
        return send(http.get().uri("/videos/{id}", id), "GET /videos/" + id);
    }

    /** Where an upload stands: what a client that lost its own state starts from. */
    public JsonNode upload(UUID id) {
        return send(http.get().uri("/videos/{id}/upload", id), "GET /videos/" + id + "/upload");
    }

    public void reportPart(UUID id, int partNumber, String etag) {
        send(http.put().uri("/videos/{id}/upload/parts/{n}", id, partNumber).body(Map.of("etag", etag)),
                "PUT /videos/" + id + "/upload/parts/" + partNumber);
    }

    public void complete(UUID id) {
        send(http.post().uri("/videos/{id}/upload/complete", id), "POST /videos/" + id + "/upload/complete");
    }

    /** Starts a viewing of a video (episode 9): {@code session} and where to resume ({@code positionSeconds}). */
    public JsonNode startViewing(String viewer, UUID video) {
        return send(http.post().uri("/me/progress/{id}/sessions", video).header("X-Viewer-Id", viewer),
                "POST /me/progress/" + video + "/sessions");
    }

    /** Reports a viewer's position; returns whether it was applied. */
    public boolean report(String viewer, UUID video, long session, long seq, double positionSeconds) {
        return send(http.put().uri("/me/progress/{id}", video).header("X-Viewer-Id", viewer)
                        .body(Map.of("session", session, "seq", seq, "positionSeconds", positionSeconds)),
                "PUT /me/progress/" + video).get("applied").asBoolean();
    }

    /** Where a viewer would resume (a new viewing's starting position). */
    public double resumeAt(String viewer, UUID video) {
        return startViewing(viewer, video).get("positionSeconds").asDouble();
    }

    /** Waits until the video has {@code status}; returns it. Fails at once if it went FAILED instead. */
    public JsonNode awaitStatus(UUID id, String status, Duration within) {
        var video = await().atMost(within).pollInterval(Duration.ofMillis(200))
                .until(() -> video(id), v -> v.get("status").asString().equals(status)
                        || v.get("status").asString().equals("FAILED"));
        if (!video.get("status").asString().equals(status)) {
            throw new AssertionError("video " + id + " is " + video.get("status").asString() + ", not " + status);
        }
        return video;
    }

    private static JsonNode send(RestClient.RequestHeadersSpec<?> request, String what) {
        return request.exchange((req, response) -> {
            var body = new String(response.getBody().readAllBytes());
            if (response.getStatusCode().isError()) {
                throw new IllegalStateException(what + " -> " + response.getStatusCode() + " " + body);
            }
            return body.isEmpty() ? JSON.nullNode() : JSON.readTree(body);
        });
    }
}
