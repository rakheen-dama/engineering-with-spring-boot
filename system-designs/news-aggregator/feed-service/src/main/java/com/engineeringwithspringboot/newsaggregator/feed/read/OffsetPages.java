package com.engineeringwithspringboot.newsaggregator.feed.read;

import com.engineeringwithspringboot.newsaggregator.feed.articles.ReadModel;

/**
 * ❌ Episode 2. Pages by number: page n is {@code OFFSET (n-1)*limit}. While a reader scrolls, new articles land at
 * the top and push everything down, so the next page starts with articles the reader already saw. (It is also
 * slower the deeper the page: Postgres reads and throws away every skipped row.)
 */
class OffsetPages implements FeedReader {

    private final ReadModel articles;
    private final FeedStats stats;

    OffsetPages(ReadModel articles, FeedStats stats) {
        this.articles = articles;
        this.stats = stats;
    }

    @Override
    public Page read(String region, int limit, String cursor) {
        int page = cursor == null ? 1 : Integer.parseInt(cursor.substring("page:".length()));
        stats.databaseQuery();
        var rows = articles.pageByOffset(region, limit, (page - 1) * limit);
        return new Page(rows, rows.size() < limit ? null : "page:" + (page + 1));
    }
}
