package com.engineeringwithspringboot.newsaggregator.systemtests.support;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/** ingestion-service's internal API: registering publishers (an operator's job) and reading what it holds. */
public final class Ingestion {

    private final RestClient http;

    public Ingestion(URI ingestion) {
        this.http = RestClient.builder().baseUrl(ingestion.toString()).build();
    }

    public JsonNode register(String id, String region, String feedUrl) {
        return http.post().uri("/publishers").body(Map.of("id", id, "name", id, "region", region, "feedUrl", feedUrl))
                .retrieve().body(JsonNode.class);
    }

    public JsonNode publisher(String id) {
        return http.get().uri("/publishers/{id}", id).retrieve().body(JsonNode.class);
    }

    /** The articles ingestion-service holds for a publisher, newest first. */
    public List<JsonNode> articles(String publisher) {
        var list = new ArrayList<JsonNode>();
        http.get().uri("/internal/articles?publisher={p}", publisher).retrieve().body(JsonNode.class)
                .forEach(list::add);
        return list;
    }
}
