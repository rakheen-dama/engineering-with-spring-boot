package com.engineeringwithspringboot.newsaggregator.feed.read;

import com.engineeringwithspringboot.newsaggregator.feed.article.ReadModel;
import java.time.Instant;

/**
 * ❌ Episode 2. The cursor is the publication time of the last article seen; the next page is everything older.
 * New articles no longer shift it. But RSS dates have one-second resolution, and a publisher's batch shares one:
 * when a page ends in the middle of such a batch, the rest of the batch is never shown.
 */
class TimestampPages implements FeedReader {

    /** Years 1 to 9999: inside what Postgres's timestamptz accepts, so a cursor can't make the query fail. */
    static final long EARLIEST = Instant.parse("0001-01-01T00:00:00Z").toEpochMilli();
    static final long LATEST = Instant.parse("9999-12-31T23:59:59.999Z").toEpochMilli();

    private final ReadModel articles;
    private final FeedStats stats;

    TimestampPages(ReadModel articles, FeedStats stats) {
        this.articles = articles;
        this.stats = stats;
    }

    @Override
    public Page read(String region, int limit, String cursor) {
        Instant before = null;
        if (cursor != null) {
            long millis = Cursors.number(cursor, "before:");
            if (millis < EARLIEST || millis > LATEST) {
                throw new BadRequest("not a feed cursor: " + cursor);
            }
            before = Instant.ofEpochMilli(millis);
        }
        stats.databaseQuery();
        var rows = before == null ? articles.firstPage(region, limit) : articles.pageBefore(region, limit, before);
        return new Page(rows, rows.size() < limit ? null
                : "before:" + rows.getLast().publishedAt().toEpochMilli());
    }
}
