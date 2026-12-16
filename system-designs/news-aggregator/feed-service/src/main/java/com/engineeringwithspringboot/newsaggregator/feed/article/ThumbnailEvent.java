package com.engineeringwithspringboot.newsaggregator.feed.article;

import java.util.Map;
import java.util.UUID;

/**
 * What arrives on {@code news.thumbnails} (spec: {@code contracts/events/thumbnail.schema.json}): the thumbnails
 * media-service made for one image of an article, as of the article's {@code articleVersion}.
 */
public record ThumbnailEvent(UUID articleId, int articleVersion, String imageUrl, Map<String, String> thumbnails) {
}
