package com.engineeringwithspringboot.newsaggregator.feed.read;

import com.engineeringwithspringboot.newsaggregator.feed.articles.ReadModel;
import java.time.Instant;

/**
 * ❌ Episode 2. The cursor is the publication time of the last article seen; the next page is everything older.
 * New articles no longer shift it. But RSS dates have one-second resolution, and a publisher's batch shares one:
 * when a page ends in the middle of such a batch, the rest of the batch is never shown.
 */
class TimestampPages implements FeedReader {

    private final ReadModel articles;
    private final FeedStats stats;

    TimestampPages(ReadModel articles, FeedStats stats) {
        this.articles = articles;
        this.stats = stats;
    }

    @Override
    public Page read(String region, int limit, String cursor) {
        stats.databaseQuery();
        var rows = cursor == null ? articles.firstPage(region, limit)
                : articles.pageBefore(region, limit, Instant.ofEpochMilli(Long.parseLong(cursor.substring(7))));
        return new Page(rows, rows.size() < limit ? null
                : "before:" + rows.getLast().publishedAt().toEpochMilli());
    }
}
