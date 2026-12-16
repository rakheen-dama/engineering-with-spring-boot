package com.engineeringwithspringboot.newsaggregator.publishers;

import java.time.Instant;

/**
 * One article as its publisher sees it. {@code guid} is the publisher's permanent id for it (RSS
 * {@code <guid isPermaLink="false">}); a correction keeps the guid and the publication time and changes the rest.
 */
public record Item(String guid, String slug, String title, String summary, String category, Instant publishedAt,
                   String image, Instant updatedAt) {
}
