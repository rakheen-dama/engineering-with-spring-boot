package com.engineeringwithspringboot.topk.systemtests.support;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/** The system as players and readers see it: through the gateway. */
public final class Api {

    /** A top-K response: its status, and the body (a top K, or a problem). */
    public record Response(int status, JsonNode body) {

        public List<Ranked> videos() {
            if (status != 200) {
                throw new AssertionError("top-k answered " + status + ": " + body);
            }
            return body.get("videos").valueStream()
                    .map(v -> new Ranked(v.get("videoId").asString(), v.get("views").asLong())).toList();
        }
    }

    private final RestClient http;

    public Api(URI gateway) {
        this.http = RestClient.builder().baseUrl(gateway.toString()).requestFactory(Http.timeouts()).build();
    }

    /**
     * Sends views as a player does, in batches of up to 5,000: one request each, with an {@code Idempotency-Key} of
     * its own (202 once Kafka has them).
     */
    public void send(List<View> views) {
        for (int i = 0; i < views.size(); i += 5000) {
            var batch = views.subList(i, Math.min(views.size(), i + 5000)).stream()
                    .map(v -> Map.of("videoId", v.videoId(), "viewerId", v.viewerId(),
                            "viewedAt", v.viewedAt().toString()))
                    .toList();
            http.post().uri("/v1/views").header("Idempotency-Key", UUID.randomUUID().toString()).body(batch)
                    .retrieve().toBodilessEntity();
        }
    }

    /** Sends one request of views with an {@code Idempotency-Key} (null: none, refused); returns the status. */
    public int send(List<View> views, String idempotencyKey) {
        var batch = views.stream()
                .map(v -> Map.of("videoId", v.videoId(), "viewerId", v.viewerId(), "viewedAt", v.viewedAt().toString()))
                .toList();
        return http.post().uri("/v1/views").headers(h -> {
            if (idempotencyKey != null) {
                h.set("Idempotency-Key", idempotencyKey);
            }
        }).body(batch).exchange((request, response) -> response.getStatusCode().value());
    }

    public Response topK(String window, int k) {
        return http.get().uri("/v1/views/top-k?window={w}&k={k}", window, k)
                .exchange((request, response) -> new Response(response.getStatusCode().value(),
                        response.bodyTo(JsonNode.class)));
    }

    public List<Ranked> top(String window, int k) {
        return topK(window, k).videos();
    }

    static boolean ok(HttpStatusCode status) {
        return status.is2xxSuccessful();
    }
}
