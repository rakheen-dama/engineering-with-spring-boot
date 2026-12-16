package com.engineeringwithspringboot.newsaggregator.ingestion.article;

import com.engineeringwithspringboot.newsaggregator.ingestion.rss.FeedItem;

/**
 * Episode 6: what makes two sightings of an article the same article. The same story arrives through more than
 * one channel (a poll, a push), and again when the publisher corrects it.
 */
public interface Identity {

    /** The key this sighting is stored under; two sightings with one key are one article. */
    String key(FeedItem item);

    /** The link a reader is sent to. */
    String url(FeedItem item);

    /** Whether a sighting of a known article may change it (a correction), or is dropped as already seen. */
    boolean acceptsCorrections();
}
