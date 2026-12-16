package com.engineeringwithspringboot.newsaggregator.ingestion.thumbnails;

import com.engineeringwithspringboot.newsaggregator.ingestion.rss.FeedItem;
import java.util.Map;
import java.util.UUID;

/** Episode 7: what happens to a new article's image before the article is stored. */
public interface ThumbnailStep {

    /** The thumbnails to store with a new article (size name to URL), or null to store it without. */
    Map<String, String> beforeStoring(UUID articleId, FeedItem item);
}
