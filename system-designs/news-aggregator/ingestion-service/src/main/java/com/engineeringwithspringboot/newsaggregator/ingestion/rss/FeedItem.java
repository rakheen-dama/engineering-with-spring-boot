package com.engineeringwithspringboot.newsaggregator.ingestion.rss;

import java.time.Instant;

/** One {@code <item>} as the publisher wrote it. {@code guid} may be null: RSS makes it optional. */
public record FeedItem(String guid, String link, String title, String summary, String category, Instant publishedAt,
                       String imageUrl) {
}
