package com.engineeringwithspringboot.newsaggregator.ingestion.thumbnails;

import com.engineeringwithspringboot.newsaggregator.ingestion.rss.FeedItem;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * ✅ Episode 7. Nothing: the article is stored and published at once, with its image URL. media-service reads it
 * from {@code news.articles}, makes the thumbnails in its own time and sends them on {@code news.thumbnails}; the
 * feed shows a placeholder until then. A slow image host, or media-service being down, delays only thumbnails.
 */
@Component
@ConditionalOnProperty(name = "ingestion.thumbnails.option", havingValue = "async", matchIfMissing = true)
class AsyncThumbnails implements ThumbnailStep {

    @Override
    public Map<String, String> beforeStoring(UUID articleId, FeedItem item) {
        return null;
    }
}
