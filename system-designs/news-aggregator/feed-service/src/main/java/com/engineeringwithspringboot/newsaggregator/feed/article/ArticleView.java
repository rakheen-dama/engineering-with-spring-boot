package com.engineeringwithspringboot.newsaggregator.feed.article;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * One article as a reader gets it (and as the cache stores it). {@code link} is the publisher's page;
 * {@code thumbnails} is null until media-service made them (the reader shows a placeholder). {@code rev} orders
 * every change to the row, so a late write never replaces a newer one in the cache.
 */
public record ArticleView(UUID id, String publisherId, String region, String category, String title, String summary,
                          String link, Instant publishedAt, Map<String, String> thumbnails, int version, long rev) {
}
