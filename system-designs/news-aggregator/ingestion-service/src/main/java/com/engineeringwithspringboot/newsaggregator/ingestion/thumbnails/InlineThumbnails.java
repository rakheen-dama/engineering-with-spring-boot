package com.engineeringwithspringboot.newsaggregator.ingestion.thumbnails;

import com.engineeringwithspringboot.newsaggregator.ingestion.IngestionProperties;
import com.engineeringwithspringboot.newsaggregator.ingestion.rss.FeedItem;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * ❌ Episode 7. Every new article waits for its thumbnails: a synchronous call to media-service, which fetches the
 * publisher's image and resizes it. It has a timeout, but while it waits the poll loop waits, and every publisher
 * behind this one in the loop waits too. If the call fails the poll fails, and the article isn't stored until a
 * later poll gets through: one slow image host, or media-service being down, stops articles reaching the feed.
 */
@Component
@ConditionalOnProperty(name = "ingestion.thumbnails.option", havingValue = "inline")
class InlineThumbnails implements ThumbnailStep {

    record Request(UUID articleId, String imageUrl) {
    }

    private final RestClient media;

    InlineThumbnails(IngestionProperties properties, RestClient.Builder builder) {
        var requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(properties.thumbnails().timeout());
        requests.setReadTimeout(properties.thumbnails().timeout());
        this.media = builder.baseUrl(properties.thumbnails().mediaUrl().toString()).requestFactory(requests).build();
    }

    @Override
    public Map<String, String> beforeStoring(UUID articleId, FeedItem item) {
        if (item.imageUrl() == null) {
            return null;
        }
        return media.post().uri("/thumbnails").body(new Request(articleId, item.imageUrl()))
                .retrieve().body(new ParameterizedTypeReference<Map<String, String>>() { });
    }
}
