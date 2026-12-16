package com.engineeringwithspringboot.newsaggregator.systemtests.support;

import java.net.URI;
import java.net.http.HttpClient;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A reader, through the gateway: feed pages and clicks. */
public final class Api {

    /** A click's answer: the status and where it sends the browser. */
    public record Click(int status, String location) {
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final RestClient http;

    public Api(URI gateway) {
        // A browser follows the redirect; the test reads it instead.
        var client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
        this.http = RestClient.builder().baseUrl(gateway.toString())
                .requestFactory(new JdkClientHttpRequestFactory(client)).build();
    }

    /** One page; {@code cursor} is the previous page's {@code next} (null for the first). */
    public JsonNode page(String region, int limit, String cursor) {
        return http.get().uri(b -> {
            b.path("/feed").queryParam("region", region).queryParam("limit", limit);
            if (cursor != null) {
                b.queryParam("cursor", "{cursor}");
            }
            return cursor == null ? b.build() : b.build(cursor);
        }).exchange((request, response) -> {
            var body = new String(response.getBody().readAllBytes());
            if (response.getStatusCode().value() != 200) {
                throw new IllegalStateException("GET /feed?region=" + region + " -> " + response.getStatusCode()
                        + " " + body);
            }
            return JSON.readTree(body);
        });
    }

    /** The first page's articles. */
    public List<JsonNode> firstPage(String region, int limit) {
        return articles(page(region, limit, null));
    }

    /** Every article of the feed, page after page, until {@code next} is null. */
    public List<JsonNode> scroll(String region, int limit) {
        var all = new ArrayList<JsonNode>();
        String cursor = null;
        do {
            var page = page(region, limit, cursor);
            all.addAll(articles(page));
            cursor = page.get("next").isNull() ? null : page.get("next").asString();
        } while (cursor != null);
        return all;
    }

    public Click click(String articleId) {
        return http.get().uri("/articles/{id}", articleId)
                .exchange((request, response) -> new Click(response.getStatusCode().value(),
                        response.getHeaders().getFirst("Location")));
    }

    public static List<JsonNode> articles(JsonNode page) {
        var list = new ArrayList<JsonNode>();
        page.get("articles").forEach(list::add);
        return list;
    }
}
