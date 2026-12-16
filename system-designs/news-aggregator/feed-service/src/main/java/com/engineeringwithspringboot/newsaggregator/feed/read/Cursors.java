package com.engineeringwithspringboot.newsaggregator.feed.read;

import com.engineeringwithspringboot.newsaggregator.feed.articles.ArticleView;
import com.engineeringwithspringboot.newsaggregator.feed.cache.FeedCache;
import java.time.Instant;
import java.util.UUID;

/**
 * The keyset cursor: the last article's sort key, {@code <published at, epoch ms>|<id>}, the same text the cache
 * sorts by. Opaque to readers.
 */
final class Cursors {

    record Key(Instant publishedAt, UUID id) {
    }

    private Cursors() {
    }

    static String after(ArticleView article) {
        return FeedCache.member(article.publishedAt(), article.id());
    }

    static Key parse(String cursor) {
        var parts = cursor.split("\\|", 2);
        if (parts.length != 2 || parts[0].length() != 13) {
            throw new IllegalArgumentException("not a feed cursor: " + cursor);
        }
        return new Key(Instant.ofEpochMilli(Long.parseLong(parts[0])), UUID.fromString(parts[1]));
    }
}
