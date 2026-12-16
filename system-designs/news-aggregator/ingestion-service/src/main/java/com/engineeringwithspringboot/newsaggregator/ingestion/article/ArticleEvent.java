package com.engineeringwithspringboot.newsaggregator.ingestion.article;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * What goes on {@code news.articles}: the article's full state at {@code version} (event-carried state transfer).
 * A consumer keeps the highest version it has seen. Spec: {@code contracts/events/article.schema.json}.
 *
 * @param thumbnails set only by episode 7's inline ❌ option; otherwise media-service sends them separately
 */
public record ArticleEvent(UUID id, int version, String publisherId, String region, String category, String url,
                           String title, String summary, Instant publishedAt, String imageUrl,
                           Map<String, String> thumbnails, Instant discoveredAt) {
}
