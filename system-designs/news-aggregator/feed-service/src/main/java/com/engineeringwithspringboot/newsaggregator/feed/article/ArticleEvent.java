package com.engineeringwithspringboot.newsaggregator.feed.article;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * What arrives on {@code news.articles} (spec: {@code contracts/events/article.schema.json}); this service's own
 * record of it, not a class shared with ingestion-service.
 */
public record ArticleEvent(UUID id, int version, String publisherId, String region, String category, String url,
                           String title, String summary, Instant publishedAt, String imageUrl,
                           Map<String, String> thumbnails, Instant discoveredAt) {
}
