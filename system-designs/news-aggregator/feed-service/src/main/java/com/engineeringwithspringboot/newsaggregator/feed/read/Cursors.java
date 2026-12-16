package com.engineeringwithspringboot.newsaggregator.feed.read;

import com.engineeringwithspringboot.newsaggregator.feed.article.ArticleView;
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
        try {
            if (parts.length != 2 || parts[0].length() != 13) {
                throw new IllegalArgumentException(cursor);
            }
            return new Key(Instant.ofEpochMilli(Long.parseLong(parts[0])), UUID.fromString(parts[1]));
        } catch (IllegalArgumentException e) {
            throw new BadRequest("not a feed cursor: " + cursor);
        }
    }

    /** A cursor with a prefix and a number ({@code page:3}, {@code before:1765...}), for the ❌ paginations. */
    static long number(String cursor, String prefix) {
        try {
            if (!cursor.startsWith(prefix)) {
                throw new NumberFormatException(cursor);
            }
            return Long.parseLong(cursor.substring(prefix.length()));
        } catch (NumberFormatException e) {
            throw new BadRequest("not a feed cursor: " + cursor);
        }
    }
}
