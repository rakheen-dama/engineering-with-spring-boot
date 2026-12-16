package com.engineeringwithspringboot.newsaggregator.systemtests.support;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/** The publishers stand-in's admin API: the tests act as publishers through it. */
public final class Newsroom {

    /** One item to publish; nulls get the stand-in's defaults. */
    public record Draft(String title, String category, Instant publishedAt, Boolean image) {

        public static Draft titled(String title) {
            return new Draft(title, null, null, null);
        }

        public static Draft at(String title, Instant publishedAt) {
            return new Draft(title, null, publishedAt, null);
        }
    }

    private final RestClient http;

    public Newsroom(URI publishers) {
        this.http = RestClient.builder().baseUrl(publishers.toString()).build();
    }

    /** Creates a publisher; returns its feed URL. */
    public String create(String id, String region, boolean websub) {
        return http.post().uri("/admin/publishers")
                .body(Map.of("id", id, "name", id, "region", region, "websub", websub))
                .retrieve().body(JsonNode.class).get("feedUrl").asString();
    }

    /** Publishes items in one batch; returns them as the publisher holds them (guid, slug, image, ...). */
    public List<JsonNode> publish(String publisher, List<Draft> drafts) {
        var body = new ArrayList<Map<String, Object>>();
        for (var draft : drafts) {
            var item = new HashMap<String, Object>();
            item.put("title", draft.title());
            item.put("category", draft.category());
            item.put("publishedAt", draft.publishedAt() == null ? null : draft.publishedAt().toString());
            item.put("image", draft.image());
            body.add(item);
        }
        var items = new ArrayList<JsonNode>();
        http.post().uri("/admin/publishers/{id}/items", publisher).body(body).retrieve().body(JsonNode.class)
                .forEach(items::add);
        return items;
    }

    public JsonNode publish(String publisher, Draft draft) {
        return publish(publisher, List.of(draft)).getFirst();
    }

    public JsonNode correctTitle(String publisher, String guid, String title) {
        return correct(publisher, guid, Map.of("title", title));
    }

    public JsonNode replaceImage(String publisher, String guid) {
        return correct(publisher, guid, Map.of("newImage", true));
    }

    private JsonNode correct(String publisher, String guid, Map<String, Object> correction) {
        return http.patch().uri("/admin/publishers/{id}/items/{guid}", publisher, guid).body(correction)
                .retrieve().body(JsonNode.class);
    }

    public void holdImages(String publisher) {
        http.post().uri("/admin/publishers/{id}/images/hold", publisher).retrieve().toBodilessEntity();
    }

    public void releaseImages(String publisher) {
        http.post().uri("/admin/publishers/{id}/images/release", publisher).retrieve().toBodilessEntity();
    }

    /** The hub loses the next {@code count} pushes for this publisher. */
    public void dropPushes(String publisher, int count) {
        http.post().uri("/admin/publishers/{id}/hub/drop?count={n}", publisher, count).retrieve()
                .toBodilessEntity();
    }

    /** Whether the hub has no subscription request left to verify. */
    public boolean hubIdle() {
        return http.get().uri("/admin/hub").retrieve().body(JsonNode.class).get("verifying").asInt() == 0;
    }

    /** What the publisher served: feedRequests, notModified, feedBytes, imageRequests, pushesSent, ... */
    public JsonNode stats(String publisher) {
        return http.get().uri("/admin/publishers/{id}/stats", publisher).retrieve().body(JsonNode.class);
    }
}
